package com.turing.md.gateway;

import com.turing.md.common.CcyPair;
import com.turing.md.common.PriceScale;
import com.turing.md.common.calendar.TenorSet;
import com.turing.md.common.config.ConfigException;
import com.turing.md.common.config.ConfigNode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * {@code gateway:} block of the aggregator config.
 * <pre>
 * gateway:
 *   bind: 0.0.0.0
 *   port: 8080
 *   staticDir: ui/dist          # omit to serve the UI bundled in the jar
 *   allowedOrigins: [https://md.example.com]
 *   auth: jwt                   # jwt | none (dev only, everyone sees everything)
 *   jwtSecretRef: env:MD_GATEWAY_JWT_SECRET
 *   conflateMs: 100             # default per subscription; clients may ask for slower, not faster than minConflateMs
 *   minConflateMs: 20
 *   maxDepth: 20
 *   softQueueKb: 512            # above this a client's updates are deferred (conflated harder)
 *   hardQueueKb: 8192           # above this the connection is dropped
 *   heartbeatSeconds: 15
 *   idleSeconds: 45
 *   authTimeoutSeconds: 10
 *   forwardTenors: SN,1W,2W,1M,2M,3M,6M,1Y   # rows of the forwards grid
 * </pre>
 */
public record GatewayConfig(String bind, int port, Path staticDir, Set<String> allowedOrigins, byte[] jwtSecret,
                            long conflateNanos, long minConflateNanos, int maxDepth, long softQueueBytes,
                            long hardQueueBytes, long heartbeatNanos, long idleNanos, long authTimeoutNanos,
                            Map<Integer, Integer> priceScales, TenorSet forwardTenors) {

    private static final long MS = 1_000_000L;
    private static final long S = 1_000_000_000L;

    public GatewayConfig {
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("port " + port);
        }
        if (minConflateNanos <= 0 || conflateNanos < minConflateNanos) {
            throw new IllegalArgumentException("conflateMs must be >= minConflateMs > 0");
        }
        if (softQueueBytes >= hardQueueBytes) {
            throw new IllegalArgumentException("softQueueKb must be below hardQueueKb");
        }
        allowedOrigins = Set.copyOf(allowedOrigins);
        priceScales = Map.copyOf(priceScales);
        if (forwardTenors == null) {
            forwardTenors = TenorSet.DEFAULT;
        }
    }

    public boolean authRequired() {
        return jwtSecret != null;
    }

    public int scaleFor(int ccyPair) {
        Integer s = priceScales.get(ccyPair);
        return s != null ? s : PriceScale.defaultFor(ccyPair);
    }

    /** Defaults for tests and the dev stack: ephemeral port, no auth, classpath UI. */
    public static GatewayConfig dev(int port) {
        return new GatewayConfig("127.0.0.1", port, null, Set.of(), null, 100 * MS, 20 * MS, 20, 512 * 1024,
                8 * 1024 * 1024, 15 * S, 45 * S, 10 * S, Map.of(), TenorSet.DEFAULT);
    }

    public GatewayConfig withSecret(byte[] secret) {
        return new GatewayConfig(bind, port, staticDir, allowedOrigins, secret, conflateNanos, minConflateNanos, maxDepth,
                softQueueBytes, hardQueueBytes, heartbeatNanos, idleNanos, authTimeoutNanos, priceScales, forwardTenors);
    }

    public GatewayConfig withTimeouts(long heartbeatNanos, long idleNanos, long authTimeoutNanos) {
        return new GatewayConfig(bind, port, staticDir, allowedOrigins, jwtSecret, conflateNanos, minConflateNanos, maxDepth,
                softQueueBytes, hardQueueBytes, heartbeatNanos, idleNanos, authTimeoutNanos, priceScales, forwardTenors);
    }

    public GatewayConfig withStaticDir(Path dir) {
        return new GatewayConfig(bind, port, dir, allowedOrigins, jwtSecret, conflateNanos, minConflateNanos, maxDepth,
                softQueueBytes, hardQueueBytes, heartbeatNanos, idleNanos, authTimeoutNanos, priceScales, forwardTenors);
    }

    public GatewayConfig withForwardTenors(TenorSet tenors) {
        return new GatewayConfig(bind, port, staticDir, allowedOrigins, jwtSecret, conflateNanos, minConflateNanos, maxDepth,
                softQueueBytes, hardQueueBytes, heartbeatNanos, idleNanos, authTimeoutNanos, priceScales, tenors);
    }

    /**
     * @param gw           the gateway node
     * @param priceScales  normaliser.priceScales (pair -&gt; scale), shared with the rest of the pipeline
     * @param secretLookup resolves "env:NAME" / "file:/path" references
     */
    public static GatewayConfig from(ConfigNode gw, ConfigNode priceScales, Function<String, String> secretLookup) {
        String auth = gw.get("auth").asString("jwt");
        byte[] secret = null;
        if ("jwt".equals(auth)) {
            String ref = gw.get("jwtSecretRef").asString(null);
            if (ref == null) {
                throw new ConfigException(gw.path() + ": auth jwt needs jwtSecretRef (or auth: none for dev)");
            }
            String s = secretLookup.apply(ref);
            if (s == null || s.isEmpty()) {
                throw new ConfigException(gw.path() + ".jwtSecretRef: " + ref + " resolved to nothing");
            }
            secret = s.getBytes(StandardCharsets.UTF_8);
        } else if (!"none".equals(auth)) {
            throw new ConfigException(gw.get("auth").path() + ": expected jwt or none, got " + auth);
        }
        Map<Integer, Integer> scales = new HashMap<>();
        if (!priceScales.isMissing()) {
            for (Map.Entry<String, String> e : priceScales.asStringMap().entrySet()) {
                scales.put(CcyPair.parse(e.getKey()), Integer.parseInt(e.getValue().trim()));
            }
        }
        String dir = gw.get("staticDir").asString(null);
        try {
            return new GatewayConfig(
                    gw.get("bind").asString("0.0.0.0"),
                    gw.get("port").asInt(8080),
                    dir == null ? null : Path.of(dir),
                    new LinkedHashSet<>(gw.get("allowedOrigins").asStringList()),
                    secret,
                    gw.get("conflateMs").asLong(100) * MS,
                    gw.get("minConflateMs").asLong(20) * MS,
                    gw.get("maxDepth").asInt(20),
                    gw.get("softQueueKb").asLong(512) * 1024,
                    gw.get("hardQueueKb").asLong(8192) * 1024,
                    gw.get("heartbeatSeconds").asLong(15) * S,
                    gw.get("idleSeconds").asLong(45) * S,
                    gw.get("authTimeoutSeconds").asLong(10) * S,
                    scales,
                    gw.get("forwardTenors").isMissing() ? TenorSet.DEFAULT : TenorSet.parse(gw.get("forwardTenors").asString(null)));
        } catch (IllegalArgumentException e) {
            throw new ConfigException(gw.path() + ": " + e.getMessage(), e);
        }
    }
}
