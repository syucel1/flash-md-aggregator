package com.turing.md.gateway.market;

import com.turing.md.common.Dates;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.common.calendar.TenorLadder;
import com.turing.md.common.forward.ForwardCurve;
import com.turing.md.common.forward.ForwardPoints;
import com.turing.md.common.forward.OutrightMath;
import com.turing.md.gateway.json.JsonWriter;
import com.turing.md.gateway.session.BookRenderer;
import com.turing.md.schema.aggregated.AggBookMirror;
import com.turing.md.schema.aggregated.FilterProfile;

import java.util.Map;
import java.util.TreeMap;

/**
 * The forwards grid of one pair: a row per tenor of the configured set plus any broken date that
 * has a book, each with the aggregated outright bid / ask, the points against the aggregated spot,
 * and how many sources make the top. Tenors nobody streams get points interpolated from their
 * neighbours (flagged, prices then derived from spot) so the grid has no holes but never pretends.
 *
 * <pre>
 * {"type":"fwdgrid","pair":"EURUSD","tradeDate":"2026-12-02","profile":"EFFECTIVE",
 *  "spot":{"valueDate":"2026-12-04","bid":"1.084950","ask":"1.085000"},
 *  "rows":[{"tenor":"1W","valueDate":"2026-12-11","bid":"1.085230","ask":"1.085300",
 *           "bidPts":"+2.8","askPts":"+3.0","sources":2,"interp":false}, ...]}
 * </pre>
 */
public final class ForwardGridRenderer {

    private final JsonWriter w = new JsonWriter();

    /** A cheap fingerprint of everything the grid depends on: re-render only when it moves. */
    public long fingerprint(int pair, InstrumentIndex index, AggBookMirror mirror) {
        long f = 17;
        long sk = index.spot(pair);
        AggBookMirror.Book s = sk == InstrumentKey.NONE ? null : mirror.book(sk);
        f = 31 * f + (s == null ? 0 : s.version());
        for (Map.Entry<Integer, Long> e : index.outrights(pair).entrySet()) {
            AggBookMirror.Book b = mirror.book(e.getValue());
            f = 31 * f + e.getKey();
            f = 31 * f + (b == null ? 0 : b.version());
        }
        return 31 * f + index.tradeDate();
    }

    public String render(int pair, String pairName, InstrumentIndex index, AggBookMirror mirror, FilterProfile profile, int scale) {
        long sk = index.spot(pair);
        AggBookMirror.Book spot = sk == InstrumentKey.NONE ? null : mirror.book(sk);
        long spotBid = spot == null ? Prices.NULL : BookRenderer.best(spot, Side.BID, profile);
        long spotAsk = spot == null ? Prices.NULL : BookRenderer.best(spot, Side.ASK, profile);
        TenorLadder ladder = index.ladder(pair);

        // pillars from the outright books we have, then the rows in date order
        ForwardCurve curve = new ForwardCurve(pair, ladder.spotDate());
        TreeMap<Integer, long[]> live = new TreeMap<>();
        for (Map.Entry<Integer, Long> e : index.outrights(pair).entrySet()) {
            AggBookMirror.Book b = mirror.book(e.getValue());
            if (b == null) {
                continue;
            }
            long bid = BookRenderer.best(b, Side.BID, profile);
            long ask = BookRenderer.best(b, Side.ASK, profile);
            if (Prices.isNull(bid) && Prices.isNull(ask)) {
                continue;
            }
            live.put(e.getKey(), new long[] {bid, ask, sources(b, profile)});
            curve.put(e.getKey(), OutrightMath.points(bid, spotBid), OutrightMath.points(ask, spotAsk), 0);
        }
        TreeMap<Integer, String> rows = new TreeMap<>();
        for (TenorLadder.Point p : ladder.points()) {
            if (p.valueDate() != ladder.spotDate()) {
                rows.put(p.valueDate(), p.label());
            }
        }
        for (Integer d : live.keySet()) {
            rows.putIfAbsent(d, Dates.toIsoString(d));
        }

        w.reset().beginObject().field("type", "fwdgrid").field("pair", pairName)
                .field("tradeDate", Dates.toIsoString(index.tradeDate())).field("profile", profile.name());
        w.name("spot").beginObject().field("valueDate", Dates.toIsoString(ladder.spotDate()));
        price("bid", spotBid, scale);
        price("ask", spotAsk, scale);
        w.endObject();
        w.name("rows").beginArray();
        for (Map.Entry<Integer, String> r : rows.entrySet()) {
            int vd = r.getKey();
            long[] l = live.get(vd);
            boolean interp = l == null;
            long bidPts;
            long askPts;
            long bid;
            long ask;
            int sources;
            if (!interp) {
                bid = l[0];
                ask = l[1];
                bidPts = OutrightMath.points(bid, spotBid);
                askPts = OutrightMath.points(ask, spotAsk);
                sources = (int) l[2];
            } else {
                ForwardCurve.Quote q = curve.quote(vd);
                bidPts = q.bidPoints();
                askPts = q.askPoints();
                bid = OutrightMath.outright(spotBid, bidPts);
                ask = OutrightMath.outright(spotAsk, askPts);
                sources = 0;
            }
            w.beginObject().field("tenor", r.getValue()).field("valueDate", Dates.toIsoString(vd));
            price("bid", bid, scale);
            price("ask", ask, scale);
            points("bidPts", bidPts, pair, scale);
            points("askPts", askPts, pair, scale);
            w.field("sources", sources).field("interp", interp);
            w.endObject();
        }
        return w.endArray().endObject().toString();
    }

    private void price(String name, long px, int scale) {
        w.name(name);
        if (Prices.isNull(px)) {
            w.nullValue();
        } else {
            w.price(px, scale);
        }
    }

    private void points(String name, long pts, int pair, int scale) {
        w.name(name);
        if (Prices.isNull(pts)) {
            w.nullValue();
        } else {
            w.value(ForwardPoints.format(pts, pair, scale));
        }
    }

    /** Distinct sources at the top level of either side. */
    private static int sources(AggBookMirror.Book b, FilterProfile profile) {
        int n = 0;
        for (Side side : Side.values()) {
            for (AggBookMirror.Level l : b.levels(side)) {
                if (BookRenderer.levelQty(l, profile) > 0) {
                    n += l.contributions();
                    break;
                }
            }
        }
        return n;
    }
}
