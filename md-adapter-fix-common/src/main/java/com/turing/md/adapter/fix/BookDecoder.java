package com.turing.md.adapter.fix;

import com.turing.md.adapter.RawEventWriter;
import com.turing.md.adapter.SequenceTracker;
import com.turing.md.adapter.fix.view.FixFieldMissing;
import com.turing.md.adapter.fix.view.FixView;
import com.turing.md.common.InstrumentState;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.schema.raw.RawSessionEvent;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;

/**
 * FIX 4.4 market data -&gt; {@link RawMdEvent}, written against {@link FixView} so it is engine
 * agnostic and unit testable with plain tag=value text.
 *
 * <p>Handles:
 * <ul>
 *   <li>35=W full refresh: a book snapshot, or (with {@link Options#ladders}) a full amount ladder</li>
 *   <li>35=X incremental refresh: one raw event per symbol run, LAST_IN_BATCH on the last</li>
 *   <li>35=f SecurityStatus: halts / resumes</li>
 *   <li>RptSeq (83) gap detection per symbol: GAP_DETECTED, drop incrementals, request a snapshot,
 *       RECOVERED on the next W (design doc 02 §4.1)</li>
 *   <li>MBO feeds: MDEntryID (278) becomes the entry id (62 bit hash of the venue's id string)</li>
 * </ul>
 */
public final class BookDecoder {

    public static final char ENTRY_BID = '0';
    public static final char ENTRY_OFFER = '1';
    public static final char ENTRY_TRADE = '2';

    private static final int NO_MD_ENTRIES = 268;
    private static final int MD_ENTRY_TYPE = 269;
    private static final int MD_ENTRY_PX = 270;
    private static final int MD_ENTRY_SIZE = 271;
    private static final int MD_ENTRY_ID = 278;
    private static final int MD_UPDATE_ACTION = 279;
    private static final int RPT_SEQ = 83;
    private static final int SYMBOL = 55;
    private static final int SETTL_DATE = 64;
    private static final int SETTL_TYPE = 63;
    private static final int QUOTE_ENTRY_ID = 299;
    private static final int EXPIRE_TIME = 126;
    private static final int SECURITY_TRADING_STATUS = 326;
    private static final DateTimeFormatter UTC_MS = DateTimeFormatter.ofPattern("yyyyMMdd-HH:mm:ss.SSS");
    private static final DateTimeFormatter UTC_S = DateTimeFormatter.ofPattern("yyyyMMdd-HH:mm:ss");

    /** Called when a symbol's book needs to be re-requested. */
    @FunctionalInterface
    public interface SnapshotRequester {
        void requestSnapshot(String symbol);
    }

    /**
     * Pulls the LP name out of a message or entry (multi-bank platforms). Empty = venue itself,
     * null = an LP we don't know: the message is dropped and counted.
     */
    @FunctionalInterface
    public interface LpResolver {
        String lpName(FixView message, FixView entry);

        LpResolver NONE = (m, e) -> "";

        /** A tag on the entry, falling back to the message (e.g. a venue specific stream / LP tag). */
        static LpResolver tag(int tag) {
            return (m, e) -> e.isSet(tag) ? e.getString(tag) : m.getString(tag, "");
        }

        /**
         * Parties block (453/448/452) with the given role, first on the entry then on the message.
         * 35 = LiquidityProvider is what most multi-bank platforms use.
         */
        static LpResolver partyRole(int role) {
            return (m, e) -> {
                String lp = partyWithRole(e, role);
                return lp != null ? lp : (lp = partyWithRole(m, role)) != null ? lp : "";
            };
        }
    }

    private static final int NO_PARTY_IDS = 453;
    private static final int PARTY_ID = 448;
    private static final int PARTY_ROLE = 452;

    static String partyWithRole(FixView v, int role) {
        int n = v.groupCount(NO_PARTY_IDS);
        for (int i = 0; i < n; i++) {
            FixView p = v.group(NO_PARTY_IDS, i);
            if (p.getInt(PARTY_ROLE, -1) == role && p.isSet(PARTY_ID)) {
                return p.getString(PARTY_ID);
            }
        }
        return null;
    }

    /** Told about every ladder published (live = QUOTE, !live = QUOTE_CANCEL), for stream bookkeeping. */
    @FunctionalInterface
    public interface LadderListener {
        void onLadder(String symbol, String lp, boolean live, long tsRecv);

        LadderListener NONE = (s, l, live, ts) -> { };
    }

    /** Which bid/offer entries count; e.g. multi-bank platforms flag indicative rungs with QuoteCondition. */
    @FunctionalInterface
    public interface EntryFilter {
        boolean accept(FixView entry);

        EntryFilter ALL = e -> true;
    }

    /**
     * Decoder behaviour per venue.
     *
     * @param ladders           35=W messages are full amount ladders (one per LP stream), not book snapshots
     * @param lp                where the LP name lives
     * @param quoteValidityNanos if the venue sends no ExpireTime, treat a ladder as valid this long (0 = no expiry)
     * @param useRptSeq         track RptSeq gaps (CLOB feeds); streamed ladders are full replacements and don't need it
     * @param entries           bid/offer entries to keep; a ladder left with none becomes a withdrawal
     */
    public record Options(boolean ladders, LpResolver lp, long quoteValidityNanos, boolean useRptSeq, EntryFilter entries) {

        public static Options book() {
            return new Options(false, LpResolver.NONE, 0, true, EntryFilter.ALL);
        }

        public static Options ladders(LpResolver lp, long quoteValidityNanos) {
            return new Options(true, lp, quoteValidityNanos, false, EntryFilter.ALL);
        }

        public Options withEntries(EntryFilter filter) {
            return new Options(ladders, lp, quoteValidityNanos, useRptSeq, filter);
        }
    }

    /** Counters for the adapter's health / metrics. */
    public static final class Stats {
        long snapshots;
        long ladders;
        long incrementals;
        long statusMessages;
        long trades;
        long droppedWhileRecovering;
        long malformed;
        long forwardSnapshots;
        long unknownLp;
        long filtered;
        long withdrawals;

        public long unknownLp() {
            return unknownLp;
        }

        public long filtered() {
            return filtered;
        }

        public long withdrawals() {
            return withdrawals;
        }

        public long snapshots() {
            return snapshots;
        }

        public long ladders() {
            return ladders;
        }

        public long incrementals() {
            return incrementals;
        }

        public long statusMessages() {
            return statusMessages;
        }

        public long trades() {
            return trades;
        }

        public long droppedWhileRecovering() {
            return droppedWhileRecovering;
        }

        public long forwardSnapshots() {
            return forwardSnapshots;
        }

        public long malformed() {
            return malformed;
        }
    }

    private final RawEventWriter writer;
    private final SnapshotRequester snapshotRequester;
    private final Options options;
    private final DecimalText px = new DecimalText();
    private final DecimalText sz = new DecimalText();
    private final Map<String, SequenceTracker> rptSeq = new HashMap<>();
    private final Map<String, Boolean> recovering = new HashMap<>();
    private final Stats stats = new Stats();
    private LadderListener ladderListener = LadderListener.NONE;

    public BookDecoder(RawEventWriter writer, SnapshotRequester snapshotRequester, Options options) {
        this.writer = writer;
        this.snapshotRequester = snapshotRequester;
        this.options = options;
    }

    public Stats stats() {
        return stats;
    }

    public void ladderListener(LadderListener l) {
        this.ladderListener = l == null ? LadderListener.NONE : l;
    }

    /** Dispatch on MsgType. Returns false for message types this decoder doesn't handle. */
    public boolean onMessage(FixView msg, long tsRecv) {
        try {
            switch (msg.msgType()) {
                case "W":
                    onSnapshot(msg, tsRecv);
                    return true;
                case "X":
                    onIncremental(msg, tsRecv);
                    return true;
                case "f":
                    onSecurityStatus(msg, tsRecv);
                    return true;
                default:
                    return false;
            }
        } catch (FixFieldMissing | NumberFormatException e) {
            stats.malformed++;
            throw e;
        }
    }

    // ------------------------------------------------------------------ 35=W

    public void onSnapshot(FixView msg, long tsRecv) {
        String symbol = msg.getString(SYMBOL);
        int seq = msg.msgSeqNum();
        int settl = msg.isSet(SETTL_DATE) ? Integer.parseInt(msg.getString(SETTL_DATE)) : 0;
        String tenor = msg.getString(SETTL_TYPE, "");
        int n = msg.groupCount(NO_MD_ENTRIES);
        String lp = options.lp().lpName(msg, n > 0 ? msg.group(NO_MD_ENTRIES, 0) : msg);
        if (lp == null) {
            stats.unknownLp++;
            return;
        }
        RawMdEvent e = writer.begin(tsRecv).kind(options.ladders() ? RawMdEvent.Kind.QUOTE : RawMdEvent.Kind.SNAPSHOT)
                .symbol(symbol).lpName(lp).tenor(tenor).venueSeq(seq).tsVenue(msg.sendingTimeNanos()).settlDate(settl)
                .flags(EventFlags.LAST_IN_BATCH);
        long lastRptSeq = -1;
        try {
            for (int i = 0; i < n; i++) {
                FixView g = msg.group(NO_MD_ENTRIES, i);
                char type = g.getChar(MD_ENTRY_TYPE);
                if (type == ENTRY_TRADE) {
                    stats.trades++;
                    continue;
                }
                if (type != ENTRY_BID && type != ENTRY_OFFER) {
                    continue;
                }
                if (options.ladders()) {
                    // quote id / expiry belong to the ladder, whichever rung carries them (even a filtered one)
                    if (g.isSet(QUOTE_ENTRY_ID) && e.quoteRef().length() == 0) {
                        e.quoteRef(g.getString(QUOTE_ENTRY_ID));
                    }
                    if (g.isSet(EXPIRE_TIME) && e.expiryNs() == 0) {
                        e.expiryNs(parseUtc(g.getString(EXPIRE_TIME)));
                    }
                }
                if (!options.entries().accept(g)) {
                    stats.filtered++;
                    continue;
                }
                addEntry(e, g, 0, type, i);
                if (g.isSet(RPT_SEQ)) {
                    lastRptSeq = Math.max(lastRptSeq, g.getInt(RPT_SEQ));
                }
            }
        } catch (RuntimeException ex) {
            writer.abandon();
            throw ex;
        }
        if (options.ladders() && e.entryCount() == 0) {
            // empty (or all indicative) ladder: the LP pulled its stream
            e.kind(RawMdEvent.Kind.QUOTE_CANCEL);
            writer.publish();
            stats.withdrawals++;
            ladderListener.onLadder(symbol, lp, false, tsRecv);
            return;
        }
        if (options.ladders() && e.expiryNs() == 0 && options.quoteValidityNanos() > 0) {
            e.expiryNs(tsRecv + options.quoteValidityNanos());
        }
        writer.publish();
        if (options.ladders()) {
            stats.ladders++;
            ladderListener.onLadder(symbol, lp, true, tsRecv);
            return;
        }
        stats.snapshots++;
        if (isForward(tenor)) {
            // a streamed forward book: full refreshes, no RptSeq, and the spot book's
            // sequence / recovery state for the same symbol must not be reset by it
            stats.forwardSnapshots++;
            return;
        }
        if (options.useRptSeq()) {
            SequenceTracker t = rptSeq.computeIfAbsent(symbol, s -> new SequenceTracker());
            t.reset(lastRptSeq >= 0 ? lastRptSeq + 1 : -1);
        }
        if (Boolean.TRUE.equals(recovering.put(symbol, Boolean.FALSE))) {
            writer.session(RawSessionEvent.Type.RECOVERED, "", symbol + " snapshot received");
        }
    }

    // ------------------------------------------------------------------ 35=X

    public void onIncremental(FixView msg, long tsRecv) {
        int n = msg.groupCount(NO_MD_ENTRIES);
        int seq = msg.msgSeqNum();
        long tsVenue = msg.sendingTimeNanos();
        String current = null;
        RawMdEvent e = null;
        try {
            for (int i = 0; i < n; i++) {
                FixView g = msg.group(NO_MD_ENTRIES, i);
                char type = g.getChar(MD_ENTRY_TYPE);
                if (type == ENTRY_TRADE) {
                    stats.trades++;
                    continue;
                }
                if (type != ENTRY_BID && type != ENTRY_OFFER) {
                    continue;
                }
                String symbol = g.isSet(SYMBOL) ? g.getString(SYMBOL) : current;
                if (symbol == null) {
                    throw new FixFieldMissing(SYMBOL, "no symbol on first entry");
                }
                if (Boolean.TRUE.equals(recovering.get(symbol))) {
                    stats.droppedWhileRecovering++;
                    continue;
                }
                if (options.useRptSeq() && g.isSet(RPT_SEQ) && !checkSequence(symbol, g.getInt(RPT_SEQ))) {
                    continue;
                }
                if (!options.entries().accept(g)) {
                    stats.filtered++;
                    continue;
                }
                if (!symbol.equals(current)) {
                    String lp = options.lp().lpName(msg, g);
                    if (lp == null) {
                        stats.unknownLp++;
                        continue;
                    }
                    if (e != null) {
                        writer.publish();
                    }
                    current = symbol;
                    e = writer.begin(tsRecv).kind(RawMdEvent.Kind.INCREMENTAL).symbol(symbol).venueSeq(seq).tsVenue(tsVenue)
                            .lpName(lp);
                }
                addEntry(e, g, g.getChar(MD_UPDATE_ACTION) - '0', type, i);
            }
        } catch (RuntimeException ex) {
            if (e != null) {
                writer.abandon();
            }
            throw ex;
        }
        if (e != null) {
            e.flags(EventFlags.LAST_IN_BATCH);
            writer.publish();
            stats.incrementals++;
        }
    }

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

    // ------------------------------------------------------------------ 35=f

    /**
     * SecurityTradingStatus (326), standard FIX values: 2 halt, 18 not available -&gt; HALTED;
     * 3 resume, 17 ready to trade -&gt; OPEN; 4 no open, 19/20 closed -&gt; CLOSED. Others are ignored.
     */
    public void onSecurityStatus(FixView msg, long tsRecv) {
        if (!msg.isSet(SECURITY_TRADING_STATUS)) {
            return;
        }
        InstrumentState state;
        switch (msg.getInt(SECURITY_TRADING_STATUS)) {
            case 2:
            case 18:
                state = InstrumentState.HALTED;
                break;
            case 3:
            case 17:
                state = InstrumentState.OPEN;
                break;
            case 4:
            case 19:
            case 20:
                state = InstrumentState.CLOSED;
                break;
            default:
                return;
        }
        writer.begin(tsRecv).kind(RawMdEvent.Kind.SECURITY_STATUS).symbol(msg.getString(SYMBOL)).venueSeq(msg.msgSeqNum())
                .tsVenue(msg.sendingTimeNanos()).statusCode(state.code()).flags(EventFlags.LAST_IN_BATCH);
        writer.publish();
        stats.statusMessages++;
    }

    // ------------------------------------------------------------------ helpers

    private void addEntry(RawMdEvent e, FixView g, int action, char type, int position) {
        long pxMantissa = 0;
        int pxExp = 0;
        if (g.isSet(MD_ENTRY_PX)) {
            px.parse(g.getString(MD_ENTRY_PX));
            pxMantissa = px.mantissa();
            pxExp = px.exponent();
        }
        long szMantissa = 0;
        int szExp = 0;
        if (g.isSet(MD_ENTRY_SIZE)) {
            sz.parse(g.getString(MD_ENTRY_SIZE));
            szMantissa = sz.mantissa();
            szExp = sz.exponent();
        }
        long entryId = g.isSet(MD_ENTRY_ID) ? entryIdOf(g.getString(MD_ENTRY_ID)) : 0;
        e.addEntry(action, type == ENTRY_BID ? 0 : 1, entryId, pxMantissa, pxExp, szMantissa, szExp, position);
    }

    /** SettlType present and not spot ("0", "SP" or empty). */
    static boolean isForward(String settlType) {
        return !settlType.isEmpty() && !"0".equals(settlType) && !"SP".equalsIgnoreCase(settlType);
    }

    /** Venue order ids are strings; books want a long. 62 bits, never 0 (0 means "market by price"). */
    static long entryIdOf(String venueId) {
        long h = 1125899906842597L;
        for (int i = 0; i < venueId.length(); i++) {
            h = 31 * h + venueId.charAt(i);
        }
        h &= 0x3FFF_FFFF_FFFF_FFFFL;
        return h == 0 ? 1 : h;
    }

    /** UTCTimestamp (yyyyMMdd-HH:mm:ss[.SSS]) to epoch nanos, 0 if unparsable. */
    public static long parseUtc(String s) {
        try {
            LocalDateTime t = LocalDateTime.parse(s, s.length() > 17 ? UTC_MS : UTC_S);
            return t.toEpochSecond(ZoneOffset.UTC) * 1_000_000_000L + t.getNano();
        } catch (DateTimeParseException e) {
            return 0;
        }
    }

    /** Session dropped: every symbol needs a fresh snapshot before incrementals mean anything again. */
    public void onSessionLost() {
        recovering.replaceAll((s, v) -> Boolean.TRUE);
    }

    public long gaps() {
        long g = 0;
        for (SequenceTracker t : rptSeq.values()) {
            g += t.gaps();
        }
        return g;
    }
}
