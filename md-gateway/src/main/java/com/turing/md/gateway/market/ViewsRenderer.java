package com.turing.md.gateway.market;

import com.turing.md.common.Prices;
import com.turing.md.gateway.json.JsonWriter;
import com.turing.md.gateway.session.SourceNames;
import com.turing.md.schema.aggregated.AggViews;

/**
 * Engine views of one instrument (sweep VWAP, full amount, combined per size band) as JSON:
 * <pre>
 * {"type":"views","pair":"EURUSD","tenor":"SP","bands":[
 *   {"size":1000000,
 *    "sweep":{"bid":{"vwap":"1.084950","worst":"1.084950","filled":1000000},"ask":{...}},
 *    "fa":{"bid":{"px":"1.084940","src":"360T:BankA","px2":null,"src2":null},"ask":{...}},
 *    "combined":{"bid":{...},"ask":{...}}}]}
 * </pre>
 */
public final class ViewsRenderer {

    private final SourceNames names;
    private final JsonWriter w = new JsonWriter();

    public ViewsRenderer(SourceNames names) {
        this.names = names;
    }

    public String render(AggViews v, String pairName, String tenor, int scale) {
        w.reset().beginObject().field("type", "views").field("pair", pairName).field("tenor", tenor);
        w.name("bands").beginArray();
        for (int b = 0; b < v.bandCount(); b++) {
            w.beginObject().field("size", v.bandSize(b));
            w.name("sweep").beginObject();
            for (int s = 0; s < 2; s++) {
                w.name(s == 0 ? "bid" : "ask").beginObject();
                price("vwap", v.sweepVwap(b, s), scale);
                price("worst", v.sweepWorst(b, s), scale);
                w.field("filled", v.sweepFilled(b, s)).endObject();
            }
            w.endObject();
            w.name("fa").beginObject();
            for (int s = 0; s < 2; s++) {
                w.name(s == 0 ? "bid" : "ask").beginObject();
                price("px", v.faPrice(b, s), scale);
                source("src", v.faSource(b, s));
                price("px2", v.faPrice2(b, s), scale);
                source("src2", v.faSource2(b, s));
                w.endObject();
            }
            w.endObject();
            w.name("combined").beginObject();
            for (int s = 0; s < 2; s++) {
                w.name(s == 0 ? "bid" : "ask").beginObject();
                price("vwap", v.combinedVwap(b, s), scale);
                price("worst", v.combinedWorst(b, s), scale);
                w.field("filled", v.combinedFilled(b, s)).endObject();
            }
            w.endObject();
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

    private void source(String name, int id) {
        w.name(name);
        if (id == 0) {
            w.nullValue();
        } else {
            w.value(names.name(id));
        }
    }
}
