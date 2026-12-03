package com.turing.md.adapter.t360;

import com.turing.md.adapter.Subscription;
import com.turing.md.adapter.fix.rfs.RfsStreamKey;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.IntFunction;

/**
 * Forward subscriptions x amounts -&gt; the RFS streams to keep open. EURUSD.1M with sizes 1m, 5m is
 * two streams; the ladder assembler joins their answers back into one ladder per LP.
 */
final class ForwardStreamPlan {

    private ForwardStreamPlan() {
    }

    static Set<RfsStreamKey> streams(Collection<Subscription> forwards, QuoteSizes sizes, IntFunction<String> venueSymbol) {
        Set<RfsStreamKey> out = new LinkedHashSet<>();
        for (Subscription s : forwards) {
            if (s.isSpot()) {
                continue;
            }
            String symbol = venueSymbol.apply(s.ccyPair());
            for (int i = 0; i < sizes.count(); i++) {
                out.add(new RfsStreamKey(symbol, s.tenor(), sizes.size(i)));
            }
        }
        return out;
    }
}
