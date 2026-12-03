package com.turing.md.client;

import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookSnapshot;
import com.turing.md.schema.aggregated.AggBookUpdate;
import com.turing.md.schema.aggregated.AggSide;

/** Hand-made md.aggregated messages for the unit tests. */
final class Agg {

    private Agg() {
    }

    static AggBook snapshot(int shard, long seq, long instrument, long[][] bids, long[][] asks) {
        AggBookSnapshot m = new AggBookSnapshot();
        m.reset();
        fill(m, shard, seq, instrument, bids, asks);
        return m;
    }

    static AggBook update(int shard, long seq, long instrument, long[][] bids, long[][] asks) {
        AggBookUpdate m = new AggBookUpdate();
        m.reset();
        fill(m, shard, seq, instrument, bids, asks);
        return m;
    }

    /** Levels {price, raw, effective, firm, contributions...}: qty 0 + no contributions = removal. */
    private static void fill(AggBook m, int shard, long seq, long instrument, long[][] bids, long[][] asks) {
        m.shardId(shard).shardSeq(seq).instrument(instrument).tsAgg(1_796_216_000_000_000_000L + seq);
        for (long[] l : bids) {
            level(m.bids(), l);
        }
        for (long[] l : asks) {
            level(m.asks(), l);
        }
    }

    private static void level(AggSide s, long[] l) {
        long raw = l[1];
        long eff = l.length > 2 ? l[2] : raw;
        long firm = l.length > 3 ? l[3] : eff;
        s.beginLevel(l[0], raw, eff, raw, firm);
        int contributions = l.length > 4 ? (int) l[4] : (raw > 0 ? 1 : 0);
        for (int k = 0; k < contributions; k++) {
            s.addContribution(0x10000 * (k + 1), raw / contributions, eff / contributions, (byte) 0, 1, k);
        }
    }
}
