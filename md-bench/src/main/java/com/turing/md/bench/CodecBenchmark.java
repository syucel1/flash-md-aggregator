package com.turing.md.bench;

import com.turing.md.common.BookAction;
import com.turing.md.common.CcyPair;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.schema.io.ByteArrayBuffer;
import com.turing.md.schema.normalised.BookDelta;
import com.turing.md.schema.normalised.QuoteLadder;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

import java.util.concurrent.TimeUnit;

/** Codec and price parsing costs. Expect single digit ns for parse, low tens of ns for the codecs. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class CodecBenchmark {

    private final BookDelta delta = new BookDelta();
    private final BookDelta deltaIn = new BookDelta();
    private final QuoteLadder ladder = new QuoteLadder();
    private final QuoteLadder ladderIn = new QuoteLadder();
    private final ByteArrayBuffer buf = new ByteArrayBuffer(4096);
    private final String priceText = "1.053125";

    @Setup
    public void setup() {
        long key = InstrumentKey.spot(CcyPair.parse("EURUSD"), 20261204);
        delta.header().venueId(1).sourceId(1 << 16).instrument(key).tsRecv(1);
        delta.set(BookAction.CHANGE, Side.BID, 1_053_120, 1_053_120, 2_000_000);
        ladder.header().venueId(2).sourceId(2 << 16 | 3).instrument(key);
        for (int i = 1; i <= 5; i++) {
            ladder.bids().add(i * 1_000_000L, 1_053_120 - i * 10L);
            ladder.asks().add(i * 1_000_000L, 1_053_130 + i * 10L);
        }
    }

    @Benchmark
    public long parsePrice() {
        return Prices.parse(priceText, 6);
    }

    @Benchmark
    public long deltaRoundTrip() {
        buf.clear();
        delta.encode(buf);
        deltaIn.decode(buf);
        return deltaIn.qty();
    }

    @Benchmark
    public long ladderRoundTrip() {
        buf.clear();
        ladder.encode(buf);
        ladderIn.decode(buf);
        return ladderIn.asks().size(4);
    }
}
