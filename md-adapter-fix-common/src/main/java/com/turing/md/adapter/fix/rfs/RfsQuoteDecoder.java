package com.turing.md.adapter.fix.rfs;

import com.turing.md.adapter.fix.BookDecoder;
import com.turing.md.adapter.fix.DecimalText;
import com.turing.md.adapter.fix.view.FixView;

import java.util.function.ToIntFunction;

/**
 * FIX 4.4 quote stream messages -&gt; {@link QuoteLadderAssembler} and {@link RfsStreams}:
 * <ul>
 *   <li>35=S Quote: QuoteReqID (131) names the stream, the LP comes from the dialect's resolver,
 *       BidPx/OfferPx (132/133) are outrights; without them BidForwardPoints / OfferForwardPoints
 *       (189/191) are used as points. BidSpotRate / OfferSpotRate (188/190) become the spot ref,
 *       ValidUntilTime (62) the band's expiry, SettlDate (64) the value date.</li>
 *   <li>35=Z QuoteCancel: QuoteCancelType (298) 4 = the whole stream, anything else = this LP's
 *       quote on this stream</li>
 *   <li>35=AG QuoteRequestReject: the stream is retried later</li>
 * </ul>
 * Engine agnostic ({@link FixView}), so it's tested on plain tag=value text.
 */
public final class RfsQuoteDecoder {

    private static final int QUOTE_REQ_ID = 131;
    private static final int QUOTE_ID = 117;
    private static final int BID_PX = 132;
    private static final int OFFER_PX = 133;
    private static final int BID_SIZE = 134;
    private static final int OFFER_SIZE = 135;
    private static final int BID_SPOT = 188;
    private static final int OFFER_SPOT = 190;
    private static final int BID_POINTS = 189;
    private static final int OFFER_POINTS = 191;
    private static final int VALID_UNTIL = 62;
    private static final int SETTL_DATE = 64;
    private static final int QUOTE_CANCEL_TYPE = 298;
    private static final int REJECT_REASON = 658;
    private static final int TEXT = 58;
    private static final int CANCEL_ALL_FOR_REQUEST = 4;

    /** Unit the venue uses for forward points. */
    public enum PointsUnit {
        /** price terms, e.g. 0.001235 (the FIX definition) */
        RATE,
        /** pips, e.g. 12.35 */
        PIPS
    }

    /** Counters. */
    public static final class Stats {
        long quotes;
        long cancels;
        long rejects;
        long unknownRequest;
        long unknownLp;
        long oneSided;

        public long quotes() {
            return quotes;
        }

        public long cancels() {
            return cancels;
        }

        public long rejects() {
            return rejects;
        }

        public long unknownRequest() {
            return unknownRequest;
        }

        public long unknownLp() {
            return unknownLp;
        }

        public long oneSided() {
            return oneSided;
        }
    }

    private final QuoteLadderAssembler ladders;
    private final RfsStreams streams;
    private final BookDecoder.LpResolver lp;
    private final PointsUnit pointsUnit;
    private final ToIntFunction<String> pipDecimals;
    private final long defaultValidityNanos;
    private final DecimalText dt = new DecimalText();
    private final Stats stats = new Stats();

    /**
     * @param pipDecimals          venue symbol -&gt; decimals of a pip (to turn RATE points into pips)
     * @param defaultValidityNanos band lifetime when the quote has no ValidUntilTime, 0 = until replaced
     */
    public RfsQuoteDecoder(QuoteLadderAssembler ladders, RfsStreams streams, BookDecoder.LpResolver lp, PointsUnit pointsUnit,
                           ToIntFunction<String> pipDecimals, long defaultValidityNanos) {
        this.ladders = ladders;
        this.streams = streams;
        this.lp = lp;
        this.pointsUnit = pointsUnit;
        this.pipDecimals = pipDecimals;
        this.defaultValidityNanos = defaultValidityNanos;
    }

    public Stats stats() {
        return stats;
    }

    /** @return false for message types this decoder doesn't handle */
    public boolean onMessage(FixView msg, long tsRecv) {
        switch (msg.msgType()) {
            case "S":
                onQuote(msg, tsRecv);
                return true;
            case "Z":
                onQuoteCancel(msg, tsRecv);
                return true;
            case "AG":
                onReject(msg, tsRecv);
                return true;
            default:
                return false;
        }
    }

    private void onQuote(FixView msg, long tsRecv) {
        String reqId = msg.getString(QUOTE_REQ_ID, "");
        RfsStreamKey key = streams.keyOf(reqId);
        if (key == null) {
            stats.unknownRequest++; // late quote for a request we already replaced or cancelled
            return;
        }
        String lpName = lp.lpName(msg, msg);
        if (lpName == null) {
            stats.unknownLp++;
            return;
        }
        streams.onQuote(reqId, tsRecv);
        boolean outright = msg.isSet(BID_PX) || msg.isSet(OFFER_PX);
        QuoteLadderAssembler.Px bid;
        QuoteLadderAssembler.Px ask;
        if (outright) {
            bid = px(msg, BID_PX);
            ask = px(msg, OFFER_PX);
        } else {
            bid = points(msg, BID_POINTS, key.symbol());
            ask = points(msg, OFFER_POINTS, key.symbol());
        }
        if (bid == null || ask == null) {
            stats.oneSided++;
        }
        long validUntil = msg.isSet(VALID_UNTIL) ? BookDecoder.parseUtc(msg.getString(VALID_UNTIL)) : 0;
        if (validUntil == 0 && defaultValidityNanos > 0) {
            validUntil = tsRecv + defaultValidityNanos;
        }
        // the band is the amount we asked for; a venue answering with a smaller size still fills that rung
        long size = key.size();
        if (msg.isSet(BID_SIZE) || msg.isSet(OFFER_SIZE)) {
            long b = msg.isSet(BID_SIZE) ? wholeUnits(msg.getString(BID_SIZE)) : Long.MAX_VALUE;
            long a = msg.isSet(OFFER_SIZE) ? wholeUnits(msg.getString(OFFER_SIZE)) : Long.MAX_VALUE;
            size = Math.min(size, Math.min(b, a));
        }
        int settl = msg.isSet(SETTL_DATE) ? Integer.parseInt(msg.getString(SETTL_DATE)) : 0;
        QuoteLadderAssembler.BandQuote q = new QuoteLadderAssembler.BandQuote(size, bid, ask, msg.getString(QUOTE_ID, ""), validUntil);
        ladders.onQuote(new QuoteLadderAssembler.LadderKey(key.symbol(), key.tenor(), lpName), q, settl, spotRef(msg), !outright,
                msg.sendingTimeNanos(), tsRecv);
        stats.quotes++;
    }

    private void onQuoteCancel(FixView msg, long tsRecv) {
        String reqId = msg.getString(QUOTE_REQ_ID, "");
        RfsStreamKey key = streams.keyOf(reqId);
        if (key == null) {
            stats.unknownRequest++;
            return;
        }
        stats.cancels++;
        if (msg.getInt(QUOTE_CANCEL_TYPE, CANCEL_ALL_FOR_REQUEST) == CANCEL_ALL_FOR_REQUEST) {
            ladders.onStreamGone(key, tsRecv);
            streams.onVenueCancel(reqId, tsRecv);
            return;
        }
        String lpName = lp.lpName(msg, msg);
        if (lpName != null) {
            ladders.onCancel(new QuoteLadderAssembler.LadderKey(key.symbol(), key.tenor(), lpName), key.size(), tsRecv);
        }
    }

    private void onReject(FixView msg, long tsRecv) {
        String reqId = msg.getString(QUOTE_REQ_ID, "");
        RfsStreamKey key = streams.keyOf(reqId);
        if (key == null) {
            stats.unknownRequest++;
            return;
        }
        stats.rejects++;
        String why = msg.getString(TEXT, "") + (msg.isSet(REJECT_REASON) ? " (" + msg.getString(REJECT_REASON) + ")" : "");
        streams.onReject(reqId, why.trim(), tsRecv);
        ladders.onStreamGone(key, tsRecv);
    }

    private QuoteLadderAssembler.Px px(FixView msg, int tag) {
        if (!msg.isSet(tag)) {
            return null;
        }
        dt.parse(msg.getString(tag));
        return new QuoteLadderAssembler.Px(dt.mantissa(), dt.exponent());
    }

    /** Points always leave here in pips (RawMdEvent's convention for PRICE_POINTS). */
    private QuoteLadderAssembler.Px points(FixView msg, int tag, String symbol) {
        if (!msg.isSet(tag)) {
            return null;
        }
        dt.parse(msg.getString(tag));
        int exp = dt.exponent();
        if (pointsUnit == PointsUnit.RATE) {
            exp += pipDecimals.applyAsInt(symbol); // 0.001235 at 4 pip decimals = 12.35 pips
        }
        return new QuoteLadderAssembler.Px(dt.mantissa(), exp);
    }

    /** Mid of the bid / offer spot rates (or whichever is there). */
    private QuoteLadderAssembler.Px spotRef(FixView msg) {
        QuoteLadderAssembler.Px b = px(msg, BID_SPOT);
        QuoteLadderAssembler.Px a = px(msg, OFFER_SPOT);
        if (b == null || a == null) {
            return b != null ? b : a;
        }
        int e = Math.min(b.exponent(), a.exponent());
        long bm = b.mantissa() * pow10(b.exponent() - e);
        long am = a.mantissa() * pow10(a.exponent() - e);
        // (b + a) / 2 = (b + a) * 5 / 10: exact, one more decimal
        return new QuoteLadderAssembler.Px((bm + am) * 5, e - 1);
    }

    private static long pow10(int n) {
        long r = 1;
        for (int i = 0; i < n; i++) {
            r *= 10;
        }
        return r;
    }

    private long wholeUnits(String s) {
        dt.parse(s);
        long m = dt.mantissa();
        int e = dt.exponent();
        while (e > 0) {
            m *= 10;
            e--;
        }
        while (e < 0) {
            m /= 10;
            e++;
        }
        return m;
    }
}
