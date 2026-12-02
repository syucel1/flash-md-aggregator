package com.turing.md.adapter;

import com.turing.md.common.SourceState;

/** Point-in-time adapter health, for the ops endpoint and metrics. */
public record AdapterHealth(SourceState state, long lastMessageNanos, long messages, long gaps, long recoveries, String detail) {
}
