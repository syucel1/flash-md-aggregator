package com.turing.md.gateway.session;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Firmness;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.gateway.json.JsonReader;
import com.turing.md.schema.aggregated.AggBookMirror;
import com.turing.md.schema.aggregated.AggBookSnapshot;
import com.turing.md.schema.aggregated.FilterProfile;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookRendererTest {

    private static final int PAIR = CcyPair.parse("EURUSD");
    private static final int LSEG = 1 << 16;
    private static final int BANKA = (2 << 16) | 1;

    private static AggBookMirror.Book book() {
        byte firm = 0;
        byte ll = (byte) (com.turing.md.common.LiquidityAttrs.LAST_LOOK_BIT | com.turing.md.common.LiquidityAttrs.FULL_AMOUNT_BIT);
        byte dup = (byte) (firm | com.turing.md.common.LiquidityAttrs.DUPLICATE_BIT);
        AggBookSnapshot m = new AggBookSnapshot();
        m.reset();
        m.shardId(0).shardSeq(1).instrument(InstrumentKey.spot(PAIR, 20261204)).tsAgg(77);
        // top bid: everything is last look -> zero under FIRM_ONLY
        m.bids().beginLevel(1_084_960, 2_000_000, 2_000_000, 0, 0);
        m.bids().addContribution(BANKA, 2_000_000, 2_000_000, ll, 1, 0);
        m.bids().beginLevel(1_084_950, 4_000_000, 3_000_000, 3_000_000, 3_000_000);
        m.bids().addContribution(LSEG, 3_000_000, 3_000_000, firm, 1, 0);
        m.bids().addContribution(LSEG, 1_000_000, 0, dup, 1, 1);
        m.asks().beginLevel(1_085_000, 1_000_000, 1_000_000, 1_000_000, 1_000_000);
        m.asks().addContribution(LSEG, 1_000_000, 1_000_000, firm, 1, 0);
        return new AggBookMirror().apply(m);
    }

    private static BookRenderer renderer() {
        SourceRegistry reg = new SourceRegistry()
                .add(new SourceInfo(LSEG, "LSEG", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 10, 2_000))
                .add(new SourceInfo(BANKA, "360T:BankA", 7, LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, 5, 3_000));
        return new BookRenderer(new SourceNames(reg));
    }

    @SuppressWarnings("unchecked")
    @Test
    void displayWithComposition() {
        Map<String, Object> m = JsonReader.parseObject(renderer().render(book(),
                new ClientSubscription(PAIR, FilterProfile.DISPLAY, 10, true, 0), 6));
        assertEquals("book", m.get("type"));
        assertEquals("EURUSD", m.get("pair"));
        assertEquals("EURUSD.SP.20261204", m.get("instrument"));
        assertEquals("1.084960", m.get("bid"));
        assertEquals("1.085000", m.get("ask"));
        assertEquals("1.0849800", m.get("mid"));
        List<Object> bids = (List<Object>) m.get("bids");
        assertEquals(2, bids.size());
        Map<String, Object> l1 = (Map<String, Object>) bids.get(1);
        assertEquals(4_000_000L, l1.get("qty"));
        List<Object> c = (List<Object>) l1.get("c");
        assertEquals(Map.of("s", "LSEG", "q", 1_000_000L, "f", "DUP"), c.get(1));
        Map<String, Object> top = (Map<String, Object>) bids.get(0);
        assertEquals("FA,LL", ((Map<String, Object>) ((List<Object>) top.get("c")).get(0)).get("f"));
        assertEquals("360T:BankA", ((Map<String, Object>) ((List<Object>) top.get("c")).get(0)).get("s"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void firmOnlySkipsLastLookLevelsAndMovesTheTop() {
        Map<String, Object> m = JsonReader.parseObject(renderer().render(book(),
                new ClientSubscription(PAIR, FilterProfile.FIRM_ONLY, 10, false, 0), 6));
        assertEquals("1.084950", m.get("bid"));
        List<Object> bids = (List<Object>) m.get("bids");
        assertEquals(1, bids.size());
        Map<String, Object> l = (Map<String, Object>) bids.get(0);
        assertEquals(3_000_000L, l.get("qty"), "duplicate counts zero");
        assertFalse(l.containsKey("c"), "no composition asked");
    }

    @SuppressWarnings("unchecked")
    @Test
    void depthLimitAndEmptySide() {
        AggBookSnapshot m = new AggBookSnapshot();
        m.reset();
        m.shardId(0).shardSeq(1).instrument(InstrumentKey.spot(PAIR, 20261204));
        for (int i = 0; i < 5; i++) {
            m.bids().beginLevel(1_084_000 - i * 10, 1_000_000, 1_000_000, 1_000_000, 1_000_000);
            m.bids().addContribution(LSEG, 1_000_000, 1_000_000, (byte) 0, 1, 0);
        }
        AggBookMirror.Book b = new AggBookMirror().apply(m);
        Map<String, Object> j = JsonReader.parseObject(renderer().render(b,
                new ClientSubscription(PAIR, FilterProfile.EFFECTIVE, 3, false, 0), 6));
        assertEquals(3, ((List<Object>) j.get("bids")).size());
        assertNull(j.get("ask"));
        assertNull(j.get("mid"));
        assertTrue((Boolean) j.get("synced"));
    }
}
