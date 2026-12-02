package com.turing.md.app;

import com.turing.md.common.InstrumentKey;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.common.SourceState;
import com.turing.md.engine.EngineListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Engine ops events to the log until the alerting pipeline exists (TRNGMD-104). */
final class LoggingEngineListener implements EngineListener {

    private static final Logger LOG = LoggerFactory.getLogger("md.engine.ops");

    private final SourceRegistry sources;

    LoggingEngineListener(SourceRegistry sources) {
        this.sources = sources;
    }

    private String name(int sourceId) {
        SourceInfo s = sources.get(sourceId);
        return s == null ? Integer.toHexString(sourceId) : s.name();
    }

    @Override
    public void onCrossedTooLong(long instrument, long bestBid, long bestAsk, long crossedForNanos) {
        LOG.warn("{} crossed for {} ms: bid {} ask {}", InstrumentKey.toString(instrument), crossedForNanos / 1_000_000, bestBid, bestAsk);
    }

    @Override
    public void onUncrossed(long instrument, long crossedForNanos) {
        LOG.info("{} uncrossed after {} ms", InstrumentKey.toString(instrument), crossedForNanos / 1_000_000);
    }

    @Override
    public void onSourceStateChange(long instrument, int sourceId, SourceState from, SourceState to) {
        if (to == SourceState.UP) {
            LOG.info("{} {}: {} -> {}", InstrumentKey.toString(instrument), name(sourceId), from, to);
        } else {
            LOG.warn("{} {}: {} -> {}", InstrumentKey.toString(instrument), name(sourceId), from, to);
        }
    }

    @Override
    public void onInstrumentHalted(long instrument, int sourceId, boolean halted) {
        LOG.warn("{} {}: {}", InstrumentKey.toString(instrument), name(sourceId), halted ? "HALTED" : "resumed");
    }
}
