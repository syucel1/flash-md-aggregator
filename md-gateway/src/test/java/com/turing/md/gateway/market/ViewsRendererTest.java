package com.turing.md.gateway.market;

import com.turing.md.common.Firmness;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.gateway.json.JsonReader;
import com.turing.md.gateway.session.SourceNames;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.turing.md.gateway.market.MarketBooks.BANKA;
import static com.turing.md.gateway.market.MarketBooks.EURUSD;
import static com.turing.md.gateway.market.MarketBooks.LSEG;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ViewsRendererTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> side(Map<String, Object> band, String view, String side) {
        return (Map<String, Object>) ((Map<String, Object>) band.get(view)).get(side);
    }

    @SuppressWarnings("unchecked")
    @Test
    void bandsWithAllThreeViews() {
        SourceRegistry reg = new SourceRegistry()
                .add(new SourceInfo(LSEG, "LSEG", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 10, 2_000))
                .add(new SourceInfo(BANKA, "360T:BankA", 7, LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, 5, 3_000));
        ViewsRenderer r = new ViewsRenderer(new SourceNames(reg));
        Map<String, Object> m = JsonReader.parseObject(
                r.render(MarketBooks.views(InstrumentKey.spot(EURUSD, 20261204), 3), "EURUSD", "SP", 6));
        assertEquals("views", m.get("type"));
        assertEquals("SP", m.get("tenor"));
        List<Object> bands = (List<Object>) m.get("bands");
        assertEquals(2, bands.size());

        Map<String, Object> b1 = (Map<String, Object>) bands.get(0);
        assertEquals(1_000_000L, b1.get("size"));
        assertEquals("1.084950", side(b1, "sweep", "bid").get("vwap"));
        Map<String, Object> faAsk = side(b1, "fa", "ask");
        assertEquals("1.085000", faAsk.get("px"));
        assertEquals("360T:BankA", faAsk.get("src"));
        assertEquals("1.085010", faAsk.get("px2"));
        assertEquals("LSEG", faAsk.get("src2"));
        assertNull(side(b1, "fa", "bid").get("px2"));
        assertNull(side(b1, "fa", "bid").get("src2"));

        Map<String, Object> b5 = (Map<String, Object>) bands.get(1);
        assertEquals(2_500_000L, side(b5, "sweep", "ask").get("filled"), "partial fill shows how much");
        assertEquals("1.085050", side(b5, "combined", "ask").get("worst"));
        assertNull(side(b5, "fa", "bid").get("px"));
    }
}
