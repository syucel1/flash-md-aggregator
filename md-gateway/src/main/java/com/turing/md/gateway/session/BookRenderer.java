package com.turing.md.gateway.session;

import com.turing.md.common.Dates;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.gateway.json.JsonWriter;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookMirror;
import com.turing.md.schema.aggregated.FilterProfile;

/**
 * Aggregated book -&gt; the JSON the trader view draws. Sizes are whole base currency units (JSON
 * numbers are exact up to 2^53, plenty), prices are strings at the pair's scale.
 *
 * <pre>
 * {"type":"book","pair":"EURUSD","instrument":"EURUSD.SP.20261204","tenor":"SP","valueDate":"2026-12-04",
 *  "v":812,"ts":1764...,
 *  "synced":true,"crossed":false,"halted":false,"profile":"EFFECTIVE",
 *  "bid":"1.08495","ask":"1.08500","mid":"1.084975",
 *  "bids":[{"px":"1.08495","qty":6000000,"c":[{"s":"LSEG","q":1000000,"f":"FA,LL"}]}], "asks":[...]}
 * </pre>
 * Contribution flags: FA full amount, LL last look, IND indicative, OFF off market, DUP duplicate
 * (same LP seen through another venue, adds nothing to the level).
 */
public final class BookRenderer {

    private final SourceNames names;
    private final JsonWriter w = new JsonWriter();
    private final StringBuilder flagBuf = new StringBuilder(16);

    public BookRenderer(SourceNames names) {
        this.names = names;
    }

    public String render(AggBookMirror.Book book, ClientSubscription sub, int scale) {
        w.reset().beginObject()
                .field("type", "book")
                .field("pair", sub.pairName())
                .field("instrument", InstrumentKey.toString(book.instrument()))
                .field("tenor", sub.tenor())
                .field("valueDate", Dates.toIsoString(InstrumentKey.valueDate(book.instrument())))
                .field("v", book.version())
                .field("ts", book.tsAgg())
                .field("synced", book.isSynced())
                .field("crossed", (book.flags() & AggBook.FLAG_CROSSED) != 0)
                .field("halted", (book.flags() & AggBook.FLAG_HALTED) != 0)
                .field("profile", sub.profile().name());
        long bestBid = best(book, Side.BID, sub.profile());
        long bestAsk = best(book, Side.ASK, sub.profile());
        priceOrNull("bid", bestBid, scale);
        priceOrNull("ask", bestAsk, scale);
        if (!Prices.isNull(bestBid) && !Prices.isNull(bestAsk)) {
            // mid carries one more digit so a half pip isn't rounded away
            w.name("mid").price((bestBid + bestAsk) * 5, scale + 1);
        } else {
            w.name("mid").nullValue();
        }
        side("bids", book, Side.BID, sub, scale);
        side("asks", book, Side.ASK, sub, scale);
        return w.endObject().toString();
    }

    private void priceOrNull(String name, long px, int scale) {
        w.name(name);
        if (Prices.isNull(px)) {
            w.nullValue();
        } else {
            w.price(px, scale);
        }
    }

    private void side(String name, AggBookMirror.Book book, Side side, ClientSubscription sub, int scale) {
        w.name(name).beginArray();
        int n = 0;
        for (AggBookMirror.Level l : book.levels(side)) {
            if (n >= sub.depth()) {
                break;
            }
            long qty = levelQty(l, sub.profile());
            if (qty <= 0) {
                continue;
            }
            n++;
            w.beginObject().name("px").price(l.price(), scale).field("qty", qty);
            if (sub.composition()) {
                w.name("c").beginArray();
                for (int k = 0; k < l.contributions(); k++) {
                    w.beginObject().field("s", names.name(l.sourceId(k))).field("q", contributionQty(l, k, sub.profile()));
                    String f = flags(l.attrs(k));
                    if (!f.isEmpty()) {
                        w.field("f", f);
                    }
                    w.endObject();
                }
                w.endArray();
            }
            w.endObject();
        }
        w.endArray();
    }

    /** Best price with a non zero size under the profile (EFFECTIVE can zero out the top level). */
    public static long best(AggBookMirror.Book book, Side side, FilterProfile p) {
        for (AggBookMirror.Level l : book.levels(side)) {
            if (levelQty(l, p) > 0) {
                return l.price();
            }
        }
        return Prices.NULL;
    }

    public static long levelQty(AggBookMirror.Level l, FilterProfile p) {
        switch (p) {
            case DISPLAY:
                return l.raw();
            case EFFECTIVE:
                return l.effective();
            case FIRM_ONLY:
                long firm = 0;
                for (int k = 0; k < l.contributions(); k++) {
                    if (LiquidityAttrs.isFirm(l.attrs(k))) {
                        firm += l.effQty(k);
                    }
                }
                return firm;
            default:
                throw new IllegalStateException();
        }
    }

    static long contributionQty(AggBookMirror.Level l, int k, FilterProfile p) {
        switch (p) {
            case DISPLAY:
                return l.qty(k);
            case EFFECTIVE:
                return l.effQty(k);
            case FIRM_ONLY:
                return LiquidityAttrs.isFirm(l.attrs(k)) ? l.effQty(k) : 0;
            default:
                throw new IllegalStateException();
        }
    }

    private String flags(byte a) {
        flagBuf.setLength(0);
        if (LiquidityAttrs.isFullAmount(a)) {
            flagBuf.append("FA,");
        }
        if (!LiquidityAttrs.isFirm(a)) {
            flagBuf.append("LL,");
        }
        if (LiquidityAttrs.isIndicative(a)) {
            flagBuf.append("IND,");
        }
        if ((a & LiquidityAttrs.OFF_MARKET_BIT) != 0) {
            flagBuf.append("OFF,");
        }
        if ((a & LiquidityAttrs.DUPLICATE_BIT) != 0) {
            flagBuf.append("DUP,");
        }
        if (flagBuf.length() > 0) {
            flagBuf.setLength(flagBuf.length() - 1);
        }
        return flagBuf.toString();
    }
}
