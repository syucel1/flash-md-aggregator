package com.turing.md.transport;

/** Stream names (design doc 04 §2). */
public final class Streams {

    public static final String NORMALISED = "md.normalised";
    public static final String CTL_CONFIG = "ctl.config";
    public static final String CTL_EVENTS = "ctl.events";

    private static final String RAW_PREFIX = "raw.";
    private static final String AGGREGATED_PREFIX = "md.aggregated.s";

    private Streams() {
    }

    public static String raw(String venueName) {
        return RAW_PREFIX + venueName.toLowerCase();
    }

    public static String aggregated(int shard) {
        if (shard < 0) {
            throw new IllegalArgumentException("shard must be >= 0");
        }
        return AGGREGATED_PREFIX + shard;
    }

    public static boolean isRaw(String stream) {
        return stream.startsWith(RAW_PREFIX);
    }

    /** Stream names become directory names, so keep them boring. */
    public static void validate(String stream) {
        if (stream == null || stream.isEmpty() || !stream.matches("[a-z0-9._-]+")) {
            throw new IllegalArgumentException("bad stream name '" + stream + "'");
        }
    }
}
