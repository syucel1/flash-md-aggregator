package com.turing.md.gateway.json;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonWriterTest {

    @Test
    void nestedStructureWithCommasInTheRightPlaces() {
        String s = new JsonWriter().beginObject().field("a", 1).name("b").beginArray().value(1).value("x").beginObject()
                .endObject().beginArray().endArray().endArray().field("c", true).name("d").nullValue().endObject().toString();
        assertEquals("{\"a\":1,\"b\":[1,\"x\",{},[]],\"c\":true,\"d\":null}", s);
    }

    @Test
    void escaping() {
        String s = new JsonWriter().value("q\"b\\n\nt\tc" + (char) 1 + (char) 0x2028).toString();
        assertEquals("\"q\\\"b\\\\n\\nt\\tc\\u0001\\u2028\"", s);
    }

    @Test
    void pricesAreStringsAtScale() {
        assertEquals("\"1.08495\"", new JsonWriter().price(108495, 5).toString());
        assertEquals("\"0.00012\"", new JsonWriter().price(12, 5).toString());
        assertEquals("\"-0.5\"", new JsonWriter().price(-5, 1).toString());
        assertEquals("\"151.2500\"", new JsonWriter().price(1512500, 4).toString());
        assertEquals("\"42\"", new JsonWriter().price(42, 0).toString());
    }

    @Test
    void doubles() {
        assertEquals("[3,0.25,null]", new JsonWriter().beginArray().value(3.0).value(0.25).value(Double.NaN).endArray()
                .toString());
    }

    @Test
    void misuseIsCaught() {
        assertThrows(IllegalStateException.class, () -> new JsonWriter().beginObject().value(1));
        assertThrows(IllegalStateException.class, () -> new JsonWriter().beginArray().endObject());
        assertThrows(IllegalStateException.class, () -> new JsonWriter().value(1).value(2));
        assertThrows(IllegalStateException.class, () -> new JsonWriter().name("x"));
        assertThrows(IllegalStateException.class, () -> new JsonWriter().beginObject().name("a").endObject());
    }

    @Test
    void resetReuses() {
        JsonWriter w = new JsonWriter();
        w.beginObject().field("a", 1).endObject();
        assertTrue(w.isComplete());
        assertEquals("[]", w.reset().beginArray().endArray().toString());
    }

    @Test
    void roundTripsThroughTheReader() {
        String s = new JsonWriter().beginObject().field("s", "h\u00e9llo \"x\"").field("n", -12).name("l").beginArray()
                .value(true).nullValue().endArray().endObject().toString();
        Map<String, Object> m = JsonReader.parseObject(s);
        assertEquals("h\u00e9llo \"x\"", m.get("s"));
        assertEquals(-12L, m.get("n"));
        assertEquals(java.util.Arrays.asList(true, null), m.get("l"));
        assertEquals(List.of("s", "n", "l"), List.copyOf(m.keySet()));
    }
}
