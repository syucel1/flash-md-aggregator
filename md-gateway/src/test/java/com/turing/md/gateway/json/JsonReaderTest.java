package com.turing.md.gateway.json;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonReaderTest {

    @Test
    void typicalClientMessage() {
        Map<String, Object> m = JsonReader.parseObject(
                " {\"op\":\"subscribe\", \"pair\":\"EURUSD\",\"depth\":10,\"composition\":true,\"x\":null, \"r\":1.5e2} ");
        assertEquals("subscribe", JsonReader.str(m, "op", null));
        assertEquals(10, JsonReader.num(m, "depth", 0));
        assertTrue(JsonReader.bool(m, "composition", false));
        assertNull(m.get("x"));
        assertEquals(150.0, m.get("r"));
        assertEquals("dflt", JsonReader.str(m, "missing", "dflt"));
    }

    @Test
    void escapesAndUnicode() {
        assertEquals("a\"b\\c/d\n\u00e9\u20ac", JsonReader.parse("\"a\\\"b\\\\c\\/d\\n\\u00e9\\u20AC\""));
    }

    @Test
    void arraysAndNesting() {
        assertEquals(List.of(1L, List.of(), Map.of("a", List.of(true, false))), JsonReader.parse("[1,[],{\"a\":[true,false]}]"));
    }

    @Test
    void strictAboutGarbage() {
        String[] bad = {"", "{", "{\"a\":1,}", "[1,]", "{\"a\" 1}", "{a:1}", "\"unterminated", "{\"a\":1} x", "tru",
            "{\"a\":1,\"a\":2}", "\"\\x\"", "\"\u0001\"", "01x", "-", "[\"\\u12\"]"};
        for (String b : bad) {
            assertThrows(JsonException.class, () -> JsonReader.parse(b), b);
        }
    }

    @Test
    void depthLimit() {
        String deep = "[".repeat(40) + "]".repeat(40);
        assertThrows(JsonException.class, () -> JsonReader.parse(deep));
        String ok = "[".repeat(10) + "]".repeat(10);
        JsonReader.parse(ok);
    }

    @Test
    void typedAccessorsComplain() {
        Map<String, Object> m = JsonReader.parseObject("{\"a\":\"1\",\"b\":1.5,\"c\":\"yes\"}");
        assertThrows(JsonException.class, () -> JsonReader.num(m, "a", 0));
        assertThrows(JsonException.class, () -> JsonReader.num(m, "b", 0));
        assertThrows(JsonException.class, () -> JsonReader.bool(m, "c", false));
        assertThrows(JsonException.class, () -> JsonReader.str(m, "b", null));
        assertThrows(JsonException.class, () -> JsonReader.parseObject("[1]"));
    }
}
