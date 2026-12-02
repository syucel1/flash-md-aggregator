package com.turing.md.engine;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Quantities;
import com.turing.md.common.config.ConfigException;
import com.turing.md.common.config.ConfigNode;
import com.turing.md.engine.ranking.CriteriaRanking;
import com.turing.md.engine.ranking.DefaultRanking;
import com.turing.md.engine.view.SizeBands;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Engine shards from the {@code engine:} section.
 *
 * <pre>
 * engine:
 *   maxDepth: 20
 *   snapshotIntervalMs: 1000
 *   crossAlertMs: 500
 *   outrightRoll: CLEAR         # or EXPIRED_ONLY, see OutrightRoll
 *   views:                      # price-for-size views (doc 03 §4); no bands = no views
 *     bands:
 *       default: 1m, 5m, 10m
 *       EURUSD: 1m, 2m, 5m, 10m, 25m, 50m
 *     allocations: false        # also publish the combined view's allocation (OQ-12)
 *   ranking: firm, priority, fresh, size
 *   duplicates:
 *     default: MAX
 *     lps:
 *       - lpId: 7
 *         policy: PREFER
 *         venue: 4
 *   shards:
 *     - id: 0
 *       pairs: [EURUSD, GBPUSD, USDJPY]
 *     - id: 1
 *       pairs: [EURGBP, AUDUSD]
 * </pre>
 * A pair may belong to one shard only; a shard without pairs takes everything (single shard set-ups).
 */
public final class EngineConfigLoader {

    private EngineConfigLoader() {
    }

    public static List<EngineConfig> shards(ConfigNode root) {
        ConfigNode e = root.get("engine");
        List<ConfigNode> shardNodes = e.get("shards").list();
        List<EngineConfig> out = new ArrayList<>();
        Set<Integer> ids = new HashSet<>();
        Set<Integer> owned = new HashSet<>();
        if (shardNodes.isEmpty()) {
            out.add(common(e, new EngineConfig(0)));
            return out;
        }
        for (ConfigNode s : shardNodes) {
            int id = s.require("id").asInt();
            if (!ids.add(id)) {
                throw new ConfigException(s.get("id").path() + ": duplicate shard id " + id);
            }
            List<String> pairNames = s.get("pairs").asStringList();
            int[] pairs = new int[pairNames.size()];
            for (int i = 0; i < pairs.length; i++) {
                try {
                    pairs[i] = CcyPair.parse(pairNames.get(i));
                } catch (IllegalArgumentException ex) {
                    throw new ConfigException(s.get("pairs").path() + ": " + ex.getMessage(), ex);
                }
                if (!owned.add(pairs[i])) {
                    throw new ConfigException(s.get("pairs").path() + ": " + pairNames.get(i) + " is already owned by another shard");
                }
            }
            out.add(common(e, new EngineConfig(id).pairs(pairs)));
        }
        return out;
    }

    public static EngineConfig shard(ConfigNode root, int shardId) {
        for (EngineConfig c : shards(root)) {
            if (c.shardId() == shardId) {
                return c;
            }
        }
        throw new ConfigException("engine.shards: no shard with id " + shardId);
    }

    static SizeBands sizeBands(ConfigNode views) {
        SizeBands b = new SizeBands().allocations(views.get("allocations").asBoolean(false));
        ConfigNode bands = views.get("bands");
        for (String k : bands.keys()) {
            ConfigNode at = bands.get(k);
            long[] sizes;
            try {
                sizes = parseSizes(at.asString());
            } catch (IllegalArgumentException ex) {
                throw new ConfigException(at.path() + ": " + ex.getMessage(), ex);
            }
            if ("default".equals(k)) {
                b.fallback(sizes);
            } else {
                int pair;
                try {
                    pair = CcyPair.parse(k);
                } catch (IllegalArgumentException ex) {
                    throw new ConfigException(at.path() + ": not a pair", ex);
                }
                b.pair(pair, sizes);
            }
        }
        return b;
    }

    private static long[] parseSizes(String spec) {
        String[] parts = spec.split("[,\\s]+");
        long[] out = new long[parts.length];
        int n = 0;
        for (String p : parts) {
            if (!p.isBlank()) {
                out[n++] = Quantities.parse(p);
            }
        }
        if (n == 0) {
            throw new IllegalArgumentException("no sizes");
        }
        return Arrays.copyOf(out, n);
    }

    private static EngineConfig common(ConfigNode e, EngineConfig c) {
        c.maxDepth(e.get("maxDepth").asInt(20))
                .snapshotIntervalMillis(e.get("snapshotIntervalMs").asLong(1_000))
                .crossAlertMillis(e.get("crossAlertMs").asLong(500));
        String roll = e.get("outrightRoll").asString("CLEAR");
        try {
            c.outrightRoll(OutrightRoll.valueOf(roll.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ex) {
            throw new ConfigException(e.get("outrightRoll").path() + ": expected CLEAR or EXPIRED_ONLY, got " + roll, ex);
        }
        String ranking = e.get("ranking").asString("");
        try {
            c.ranking(ranking.isBlank() ? new DefaultRanking() : CriteriaRanking.parse(ranking));
        } catch (IllegalArgumentException ex) {
            throw new ConfigException(e.get("ranking").path() + ": " + ex.getMessage(), ex);
        }
        c.sizeBands(sizeBands(e.get("views")));
        ConfigNode d = e.get("duplicates");
        c.defaultDuplicatePolicy(d.get("default").asEnum(DuplicatePolicy.class, DuplicatePolicy.MAX));
        for (ConfigNode lp : d.get("lps").list()) {
            int lpId = lp.require("lpId").asInt();
            DuplicatePolicy p = lp.require("policy").asEnum(DuplicatePolicy.class);
            if (p == DuplicatePolicy.PREFER) {
                c.preferVenue(lpId, lp.require("venue").asInt());
            } else {
                c.duplicatePolicy(lpId, p);
            }
        }
        return c;
    }
}
