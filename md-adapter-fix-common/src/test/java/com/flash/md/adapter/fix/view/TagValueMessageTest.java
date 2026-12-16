package com.flash.md.adapter.fix.view;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TagValueMessageTest {

    @Test
    void headerAndBodyFields() {
        TagValueMessage m = TagValueMessage.parse("8=FIX.4.4\u00019=12\u000135=W\u000134=42\u000152=20261202-10:15:30.250\u000155=EUR/USD\u0001");
        assertEquals("W", m.msgType());
        assertEquals(42, m.msgSeqNum());
        assertEquals("EUR/USD", m.getString(55));
        assertTrue(m.sendingTimeNanos() > 0);
        assertEquals(250_000_000L, m.sendingTimeNanos() % 1_000_000_000L);
    }

    @Test
    void pipeSeparatedIsAcceptedToo() {
        TagValueMessage m = TagValueMessage.parse("35=0|34=1|");
        assertEquals("0", m.msgType());
        assertEquals(0, m.groupCount(268));
    }

    @Test
    void snapshotGroupsAreDelimitedByEntryType() {
        TagValueMessage m = TagValueMessage.parse("35=W|55=EUR/USD|268=3|269=0|270=1.1|271=1|269=0|270=1.0|269=1|270=1.2|271=3|");
        assertEquals(3, m.groupCount(268));
        assertEquals('0', m.group(268, 1).getChar(269));
        assertFalse(m.group(268, 1).isSet(271));
        assertEquals("3", m.group(268, 2).getString(271));
    }

    @Test
    void incrementalGroupsAreDelimitedByUpdateAction() {
        TagValueMessage m = TagValueMessage.parse("35=X|268=2|279=0|269=0|55=EUR/USD|270=1.1|279=2|269=1|270=1.2|");
        assertEquals(2, m.groupCount(268));
        assertEquals(2, m.group(268, 1).getInt(279));
        assertFalse(m.group(268, 1).isSet(55));
    }

    @Test
    void nestedPartiesInsideEntries() {
        TagValueMessage m = TagValueMessage.parse("35=W|268=2|269=0|270=1|453=2|448=LP1|452=35|448=TRADER1|452=1|269=1|270=2|453=1|448=LP2|452=35|");
        FixView e0 = m.group(268, 0);
        assertEquals(2, e0.groupCount(453));
        assertEquals("TRADER1", e0.group(453, 1).getString(448));
        assertEquals("LP2", m.group(268, 1).group(453, 0).getString(448));
    }

    @Test
    void trailerFieldsAfterAGroupLandOnTheMessage() {
        TagValueMessage m = TagValueMessage.parse("35=W|268=1|269=0|270=1|10=123|");
        assertEquals("123", m.getString(10));
        assertFalse(m.group(268, 0).isSet(10));
    }

    @Test
    void missingFieldsAndBadInput() {
        TagValueMessage m = TagValueMessage.parse("35=W|");
        FixFieldMissing e = assertThrows(FixFieldMissing.class, () -> m.getString(55));
        assertEquals(55, e.tag());
        assertEquals("dflt", m.getString(55, "dflt"));
        assertThrows(FixFieldMissing.class, () -> m.group(268, 0));
        assertThrows(IllegalArgumentException.class, () -> TagValueMessage.parse("35=W|oops|"));
        assertThrows(IllegalArgumentException.class, () -> TagValueMessage.parse("35=W|268=2|269=0|270=1|"));
    }

    @Test
    void customDictionary() {
        GroupDictionary d = new GroupDictionary().define(9000, 9001, 9002);
        TagValueMessage m = TagValueMessage.parse("35=U1|9000=2|9001=a|9002=b|9001=c|", d);
        assertEquals(2, m.groupCount(9000));
        assertEquals("c", m.group(9000, 1).getString(9001));
    }
}
