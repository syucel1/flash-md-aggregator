package com.flash.md.adapter;

import com.flash.md.common.SourceState;

/** Point-in-time adapter health, for the ops endpoint and metrics. */
public record AdapterHealth(SourceState state, long lastMessageNanos, long messages, long gaps, long recoveries, String detail) {
}
