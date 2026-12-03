package com.turing.md.schema;

/**
 * Registry of message type ids. Grouped by stream:
 * <ul>
 *   <li>1x  raw.&lt;venue&gt; (venue decoded, not normalised)</li>
 *   <li>2x  md.normalised</li>
 *   <li>4x  md.aggregated.sN</li>
 *   <li>6x  ctl.*</li>
 * </ul>
 * Ids are persisted in queue files. Retire, never re-use. The schema description lives in
 * {@code src/main/resources/schema/md-messages.schema} and a test keeps the two in sync.
 */
public final class MessageTypes {

    public static final int RAW_MD_EVENT = 10;
    public static final int RAW_SESSION_EVENT = 11;

    public static final int BOOK_SNAPSHOT = 20;
    public static final int BOOK_DELTA = 21;
    public static final int QUOTE_LADDER = 22;
    public static final int QUOTE_CANCEL = 23;
    public static final int SOURCE_STATUS = 24;
    public static final int INSTRUMENT_STATUS = 25;
    public static final int TRADE_PRINT = 26;
    public static final int HEARTBEAT = 27;

    public static final int AGG_BOOK_UPDATE = 40;
    public static final int AGG_BOOK_SNAPSHOT = 41;
    public static final int AGG_VIEWS = 42;

    public static final int TRADE_DATE_ROLL = 60;

    public static final int MAX_TYPE_ID = 127;

    private MessageTypes() {
    }

    public static String name(int typeId) {
        switch (typeId) {
            case RAW_MD_EVENT:
                return "RawMdEvent";
            case RAW_SESSION_EVENT:
                return "RawSessionEvent";
            case BOOK_SNAPSHOT:
                return "BookSnapshot";
            case BOOK_DELTA:
                return "BookDelta";
            case QUOTE_LADDER:
                return "QuoteLadder";
            case QUOTE_CANCEL:
                return "QuoteCancel";
            case SOURCE_STATUS:
                return "SourceStatus";
            case INSTRUMENT_STATUS:
                return "InstrumentStatus";
            case TRADE_PRINT:
                return "TradePrint";
            case HEARTBEAT:
                return "Heartbeat";
            case AGG_BOOK_UPDATE:
                return "AggBookUpdate";
            case AGG_BOOK_SNAPSHOT:
                return "AggBookSnapshot";
            case AGG_VIEWS:
                return "AggViews";
            case TRADE_DATE_ROLL:
                return "TradeDateRoll";
            default:
                return "Unknown(" + typeId + ")";
        }
    }
}
