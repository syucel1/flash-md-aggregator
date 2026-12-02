package com.turing.md.adapter;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SequenceTrackerTest {

    @Test
    void detectsGapsAndDuplicates() {
        SequenceTracker t = new SequenceTracker();
        assertEquals(SequenceTracker.Result.FIRST, t.onSequence(100));
        assertEquals(SequenceTracker.Result.OK, t.onSequence(101));
        assertEquals(SequenceTracker.Result.DUPLICATE, t.onSequence(101));
        assertEquals(SequenceTracker.Result.GAP, t.onSequence(105));
        assertEquals("missing 102..104", t.lastGapText());
        assertEquals(1, t.gaps());
        assertEquals(SequenceTracker.Result.OK, t.onSequence(106));
        t.reset(140);
        assertEquals(SequenceTracker.Result.DUPLICATE, t.onSequence(139));
        assertEquals(SequenceTracker.Result.OK, t.onSequence(140));
        t.reset(-1);
        assertEquals(SequenceTracker.Result.FIRST, t.onSequence(7));
    }
}
