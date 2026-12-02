package com.turing.md.common;

import com.turing.md.common.collections.Long2ObjectHashMap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** All configured sources, looked up by packed source id on the hot path (no boxing). */
public final class SourceRegistry {

    private final Long2ObjectHashMap<SourceInfo> byId = new Long2ObjectHashMap<>(64);
    private final List<SourceInfo> all = new ArrayList<>();

    public SourceRegistry add(SourceInfo info) {
        if (byId.get(info.sourceId()) != null) {
            throw new IllegalStateException("duplicate source " + info.sourceId() + " (" + info.name() + ")");
        }
        byId.put(info.sourceId(), info);
        all.add(info);
        return this;
    }

    public SourceInfo get(int sourceId) {
        return byId.get(sourceId);
    }

    public SourceInfo require(int sourceId) {
        SourceInfo info = byId.get(sourceId);
        if (info == null) {
            throw new IllegalArgumentException("unknown source id " + sourceId + " (venue " + SourceIds.venueId(sourceId)
                    + ", slot " + SourceIds.lpSlot(sourceId) + ")");
        }
        return info;
    }

    public SourceInfo byName(String name) {
        for (SourceInfo s : all) {
            if (s.name().equalsIgnoreCase(name)) {
                return s;
            }
        }
        return null;
    }

    public List<SourceInfo> all() {
        return Collections.unmodifiableList(all);
    }

    public int size() {
        return all.size();
    }
}
