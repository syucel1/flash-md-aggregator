package com.turing.md.adapter.lseg;

import com.turing.md.adapter.fix.view.TagValueMessage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TouchedSymbolsTest {

    @Test
    void snapshotHasOneSymbol() {
        List<String> out = new ArrayList<>();
        assertEquals(1, TouchedSymbols.forEach(TagValueMessage.parse("35=W|55=EUR/USD|268=1|269=0|270=1|"), out::add));
        assertEquals(List.of("EUR/USD"), out);
    }

    @Test
    void incrementalRunsWithCarryOver() {
        List<String> out = new ArrayList<>();
        int n = TouchedSymbols.forEach(TagValueMessage.parse("35=X|268=4|279=0|269=0|55=EUR/USD|270=1"
                + "|279=0|269=1|270=2|279=1|269=0|55=USD/JPY|270=150|279=2|269=0|55=EUR/USD|270=1|"), out::add);
        assertEquals(3, n);
        assertEquals(List.of("EUR/USD", "USD/JPY", "EUR/USD"), out);
    }
}
