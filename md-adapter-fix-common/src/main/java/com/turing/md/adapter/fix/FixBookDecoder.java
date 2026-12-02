package com.turing.md.adapter.fix;

import com.turing.md.adapter.RawEventWriter;
import com.turing.md.adapter.SequenceTracker;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.schema.raw.RawSessionEvent;
import quickfix.FieldNotFound;
import quickfix.Group;
import quickfix.Message;
import quickfix.field.MDEntryID;
import quickfix.field.MDEntryPx;
import quickfix.field.MDEntrySize;
import quickfix.field.MDEntryType;
import quickfix.field.MDUpdateAction;
import quickfix.field.MsgSeqNum;
import quickfix.field.NoMDEntries;
import quickfix.field.RptSeq;
import quickfix.field.SendingTime;
import quickfix.field.SettlDate;
import quickfix.field.Symbol;
import quickfix.fix44.MarketDataIncrementalRefresh;
import quickfix.fix44.MarketDataSnapshotFullRefresh;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

/**
 * Decodes FIX 4.4 book messages (35=W full refresh, 35=X incremental) into {@link RawMdEvent}s.
 *
 * <p>Gap handling (design doc 02 §4.1): if the venue sends RptSeq (83) per entry we track it per
 * symbol. On a gap we publish GAP_DETECTED (the normaliser marks the source RECOVERING and the
 * engine stops using the book), drop incrementals for that symbol and ask the adapter to re-request
 * a snapshot. The next 35=W for the symbol clears the state and we publish RECOVERED.
 *
 * <p>Prices and sizes are passed through as decimal mantissa/exponent from the text on the wire.
 */
public final class FixBookDecoder {

    public static final char ENTRY_BID = '0';
    public static final char ENTRY_OFFER = '1';
    public static final char ENTRY_TRADE = '2';

    /** Called when a symbol's book needs to be re-requested. */
    @FunctionalInterface
    public interface SnapshotRequester {
        void requestSnapshot(String symbol);
    }

    private final RawEventWriter writer;
    private final SnapshotRequester snapshotRequester;
    private final DecimalText px = new DecimalText();
    private final DecimalText sz = new DecimalText();
    private final Map<String, SequenceTracker> rptSeq = new HashMap<>();
    private final Map<String, Boolean> recovering = new HashMap<>();
    private final MarketDataSnapshotFullRefresh.NoMDEntries snapGroup = new MarketDataSnapshotFullRefresh.NoMDEntries();
    private final MarketDataIncrementalRefresh.NoMDEntries incGroup = new MarketDataIncrementalRefresh.NoMDEntries();

    private long snapshots;
    private long incrementals;
    private long droppedWhileRecovering;

    public FixBookDecoder(RawEventWriter writer, SnapshotRequester snapshotRequester) {
        this.writer = writer;
        this.snapshotRequester = snapshotRequester;
    }

    public void onSnapshot(Message msg, long tsRecv) throws FieldNotFound {
        // read everything that can throw FieldNotFound before begin(), so we never leave an event half open
        String symbol = msg.getString(Symbol.FIELD);
        long seqNum = msg.getHeader().getInt(MsgSeqNum.FIELD);
        int settlDate = msg.isSetField(SettlDate.FIELD) ? Integer.parseInt(msg.getString(SettlDate.FIELD)) : 0;
        int n = msg.isSetField(NoMDEntries.FIELD) ? msg.getInt(NoMDEntries.FIELD) : 0;
        RawMdEvent e = writer.begin(tsRecv).kind(RawMdEvent.Kind.SNAPSHOT).symbol(symbol)
                .venueSeq(seqNum).tsVenue(sendingTimeNanos(msg)).settlDate(settlDate)
                .flags(EventFlags.LAST_IN_BATCH);
        long lastRptSeq = -1;
        try {
            for (int i = 1; i <= n; i++) {
                    msg.getGroup(i, snapGroup);
                    char type = snapGroup.getChar(MDEntryType.FIELD);
                    if (type != ENTRY_BID && type != ENTRY_OFFER) {
                        continue;
                    }
                    addEntry(e, snapGroup, 0, type, i - 1);
                    if (snapGroup.isSetField(RptSeq.FIELD)) {
                        lastRptSeq = Math.max(lastRptSeq, snapGroup.getInt(RptSeq.FIELD));
                    }
                }
            } catch (FieldNotFound | RuntimeException ex) {
                writer.abandon();
                throw ex;
            }
            writer.publish();
            snapshots++;

            SequenceTracker t = rptSeq.computeIfAbsent(symbol, s -> new SequenceTracker());
            t.reset(lastRptSeq >= 0 ? lastRptSeq + 1 : -1);
            if (Boolean.TRUE.equals(recovering.put(symbol, Boolean.FALSE))) {
                writer.session(RawSessionEvent.Type.RECOVERED, "", symbol + " snapshot received");
            }
        }

        /**
         * One 35=X can carry several symbols; we emit one RawMdEvent per symbol run, LAST_IN_BATCH
         * on the last one so the engine recomputes once per venue message.
         */
        public void onIncremental(Message msg, long tsRecv) throws FieldNotFound {
            int n = msg.getInt(NoMDEntries.FIELD);
            long seqNum = msg.getHeader().getInt(MsgSeqNum.FIELD);
            long tsVenue = sendingTimeNanos(msg);
            String current = null;
            RawMdEvent e = null;
            try {
                for (int i = 1; i <= n; i++) {
                msg.getGroup(i, incGroup);
                char type = incGroup.getChar(MDEntryType.FIELD);
                if (type != ENTRY_BID && type != ENTRY_OFFER) {
                    continue;
                }
                String symbol = incGroup.isSetField(Symbol.FIELD) ? incGroup.getString(Symbol.FIELD) : current;
                if (symbol == null) {
                    throw new FieldNotFound(Symbol.FIELD);
                }
                if (Boolean.TRUE.equals(recovering.get(symbol))) {
                    droppedWhileRecovering++;
                    continue;
                }
                if (incGroup.isSetField(RptSeq.FIELD) && !checkSequence(symbol, incGroup.getInt(RptSeq.FIELD))) {
                    continue;
                }
                if (!symbol.equals(current)) {
                    if (e != null) {
                        writer.publish();
                    }
                    current = symbol;
                    e = writer.begin(tsRecv).kind(RawMdEvent.Kind.INCREMENTAL).symbol(symbol).venueSeq(seqNum).tsVenue(tsVenue);
                }
                char action = incGroup.getChar(MDUpdateAction.FIELD);
                addEntry(e, incGroup, action - '0', type, i - 1);
            }
        } catch (FieldNotFound | RuntimeException ex) {
            if (e != null) {
                writer.abandon();
            }
            throw ex;
        }
        if (e != null) {
            e.flags(EventFlags.LAST_IN_BATCH);
            writer.publish();
            incrementals++;
        }
    }

    /** @return false if the entry must be dropped (gap or duplicate) */
    private boolean checkSequence(String symbol, int seq) {
        SequenceTracker t = rptSeq.computeIfAbsent(symbol, s -> new SequenceTracker());
        switch (t.onSequence(seq)) {
            case OK:
            case FIRST:
                return true;
            case DUPLICATE:
                return false;
            case GAP:
                recovering.put(symbol, Boolean.TRUE);
                writer.session(RawSessionEvent.Type.GAP_DETECTED, "", symbol + " " + t.lastGapText());
                snapshotRequester.requestSnapshot(symbol);
                return false;
            default:
                throw new IllegalStateException();
        }
    }

    private void addEntry(RawMdEvent e, Group g, int action, char type, int position) throws FieldNotFound {
        int side = type == ENTRY_BID ? 0 : 1;
        long pxMantissa = 0;
        int pxExp = 0;
        if (g.isSetField(MDEntryPx.FIELD)) {
            px.parse(g.getString(MDEntryPx.FIELD));
            pxMantissa = px.mantissa();
            pxExp = px.exponent();
        }
        long szMantissa = 0;
        int szExp = 0;
        if (g.isSetField(MDEntrySize.FIELD)) {
            sz.parse(g.getString(MDEntrySize.FIELD));
            szMantissa = sz.mantissa();
            szExp = sz.exponent();
        }
        long entryId = g.isSetField(MDEntryID.FIELD) ? g.getString(MDEntryID.FIELD).hashCode() & 0x7FFF_FFFFL : 0;
        e.addEntry(action, side, entryId, pxMantissa, pxExp, szMantissa, szExp, position);
    }

    private static long sendingTimeNanos(Message msg) {
        try {
            LocalDateTime t = msg.getHeader().getUtcTimeStamp(SendingTime.FIELD);
            return t.toEpochSecond(ZoneOffset.UTC) * 1_000_000_000L + t.getNano();
        } catch (FieldNotFound e) {
            return 0;
        }
    }

    /** Marks every symbol as recovering (session dropped) so incrementals are ignored until fresh snapshots. */
    public void onSessionLost() {
        recovering.replaceAll((s, v) -> Boolean.TRUE);
    }

    public long snapshots() {
        return snapshots;
    }

    public long incrementals() {
        return incrementals;
    }

    public long droppedWhileRecovering() {
        return droppedWhileRecovering;
    }

    public long gaps() {
        long g = 0;
        for (SequenceTracker t : rptSeq.values()) {
            g += t.gaps();
        }
        return g;
    }
}
