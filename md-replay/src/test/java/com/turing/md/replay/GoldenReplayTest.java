package com.turing.md.replay;

import com.turing.md.engine.EngineConfig;
import com.turing.md.transport.Streams;
import com.turing.md.transport.inmem.InMemoryTransport;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The engine's output for a fixed md.normalised stream is pinned by a SHA-256 in
 * src/test/resources/golden. If you changed engine behaviour on purpose, run
 * {@code ./gradlew :md-replay:run --args="--synthetic 42 --events 20000"} and update the file in
 * the same commit, with the reason in the commit message.
 */
class GoldenReplayTest {

    private static final long SEED = 42;
    private static final int EVENTS = 20_000;

    private static ReplayRunner.Result replay() {
        InMemoryTransport input = new InMemoryTransport();
        new SyntheticNormalisedFeed(SEED, EVENTS).writeTo(input.publisher(Streams.NORMALISED));
        return ReplayRunner.run(input, SyntheticNormalisedFeed.sources(), new EngineConfig(0));
    }

    @Test
    void sameInputGivesSameOutputEveryTime() {
        ReplayRunner.Result a = replay();
        ReplayRunner.Result b = replay();
        assertEquals(a.sha256(), b.sha256());
        assertEquals(a.outputMessages(), b.outputMessages());
        assertTrue(a.outputMessages() > 1_000, "the feed should produce plenty of output: " + a.outputMessages());
    }

    @Test
    void feedExercisesWhatWeThinkItDoes() {
        ReplayRunner.Result r = replay();
        assertTrue(r.stats().spotRekeys() >= 9, "3 venues x 3 pairs moved to the new spot date: " + r.stats());
        assertTrue(r.stats().staleTransitions() > 0, "quiet period produced stale sources: " + r.stats());
        assertTrue(r.stats().snapshotsPublished() > 0, r.stats().toString());
        assertEquals(0, r.stats().unknownSource());
    }

    @Test
    void outputMatchesTheGoldenFingerprint() throws IOException {
        String expected;
        try (InputStream is = getClass().getResourceAsStream("/golden/engine-replay-seed42.sha256")) {
            assertNotNull(is, "golden file missing");
            expected = new String(is.readAllBytes(), StandardCharsets.US_ASCII).trim();
        }
        assertEquals(expected, replay().sha256(),
                "engine output changed. Intentional? regenerate the golden file (see class javadoc)");
    }
}
