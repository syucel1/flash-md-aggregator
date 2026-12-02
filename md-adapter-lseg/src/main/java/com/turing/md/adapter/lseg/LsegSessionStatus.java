package com.turing.md.adapter.lseg;

import com.turing.md.adapter.RawEventWriter;
import com.turing.md.adapter.fix.view.FixView;
import com.turing.md.common.InstrumentState;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.raw.RawMdEvent;

import java.util.Collection;

/**
 * TradingSessionStatus (35=h) is venue wide: a halt of the trading session halts every book.
 * The engine only understands per instrument status, so this fans one 35=h out to a SECURITY_STATUS
 * raw event per subscribed symbol. Per symbol 35=f is handled by the common BookDecoder.
 *
 * <p>TradSesStatus (340): 1 halted, 2 open, 3 closed, 4 pre-open, 5 pre-close, 6 request rejected.
 * Pre-open and pre-close keep books visible but we flag them as HALTED: no firm liquidity there.
 */
public final class LsegSessionStatus {

    private static final int TRAD_SES_STATUS = 340;
    private static final int TRADING_SESSION_ID = 336;

    private final RawEventWriter writer;
    private InstrumentState lastState;
    private String lastSessionId = "";

    public LsegSessionStatus(RawEventWriter writer) {
        this.writer = writer;
    }

    /** null for statuses that don't change what we show (e.g. 6, rejected status request). */
    static InstrumentState map(int tradSesStatus) {
        switch (tradSesStatus) {
            case 1:
            case 4:
            case 5:
                return InstrumentState.HALTED;
            case 2:
                return InstrumentState.OPEN;
            case 3:
                return InstrumentState.CLOSED;
            default:
                return null;
        }
    }

    /** @return number of raw events written */
    public int onTradingSessionStatus(FixView msg, Collection<String> venueSymbols, long tsRecv) {
        if (!msg.isSet(TRAD_SES_STATUS)) {
            return 0;
        }
        InstrumentState state = map(msg.getInt(TRAD_SES_STATUS));
        if (state == null) {
            return 0;
        }
        lastState = state;
        lastSessionId = msg.getString(TRADING_SESSION_ID, "");
        int n = 0;
        long tsVenue = msg.sendingTimeNanos();
        for (String symbol : venueSymbols) {
            writer.begin(tsRecv).kind(RawMdEvent.Kind.SECURITY_STATUS).symbol(symbol).venueSeq(msg.msgSeqNum())
                    .tsVenue(tsVenue).statusCode(state.code()).flags(EventFlags.LAST_IN_BATCH);
            writer.publish();
            n++;
        }
        return n;
    }

    /** Last session wide state seen, null before the first 35=h. */
    public InstrumentState lastState() {
        return lastState;
    }

    public String lastSessionId() {
        return lastSessionId;
    }
}
