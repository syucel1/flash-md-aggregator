package com.turing.md.gateway.session;

import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;

import java.util.HashMap;
import java.util.Map;

/** sourceId -&gt; display name, falling back to the hex id for anything not configured. */
public final class SourceNames {

    private final Map<Integer, String> names = new HashMap<>();

    public SourceNames(SourceRegistry sources) {
        for (SourceInfo s : sources.all()) {
            names.put(s.sourceId(), s.name());
        }
    }

    public String name(int sourceId) {
        String n = names.get(sourceId);
        return n != null ? n : "src:" + Integer.toHexString(sourceId);
    }
}
