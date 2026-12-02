package com.turing.md.common;

/**
 * Static description of a source, from config. The engine reads liquidity type / firmness /
 * LP id from here when the venue does not send them per message.
 *
 * @param sourceId     packed id, see {@link SourceIds}
 * @param name         display name, e.g. "LSEG" or "360T:BankA"
 * @param lpId         global LP id (same bank on two venues = same lpId), 0 if unknown/anonymous
 * @param liquidityType default liquidity type of this source
 * @param firmness     default firmness
 * @param priority     ranking priority, higher is preferred (design doc 03 §5)
 * @param staleAfterMs no update for this long =&gt; STALE
 */
public record SourceInfo(int sourceId, String name, int lpId, LiquidityType liquidityType, Firmness firmness,
                         int priority, long staleAfterMs) {

    public SourceInfo {
        if (sourceId == SourceIds.NONE) {
            throw new IllegalArgumentException("sourceId must be set");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must be set");
        }
        if (staleAfterMs <= 0) {
            throw new IllegalArgumentException("staleAfterMs must be > 0 for " + name);
        }
    }

    public int venueId() {
        return SourceIds.venueId(sourceId);
    }

    public byte defaultAttrs(EntryKind kind) {
        return LiquidityAttrs.of(liquidityType, firmness, kind);
    }
}
