package com.flash.md.app;

import com.flash.md.adapter.VenueAdapter;
import com.flash.md.adapter.VenueConfig;
import com.flash.md.adapter.VenueConfigs;
import com.flash.md.adapter.lseg.LsegMatchingAdapter;
import com.flash.md.adapter.t360.T360Adapter;
import com.flash.md.sim.SimAdapter;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * adapter.type -&gt; adapter. New venues register here; the rest of the process (transport,
 * symbology, subscriptions, shutdown) is the same for all of them.
 */
public final class AdapterFactory {

    private final Map<String, Function<VenueConfig, VenueAdapter>> byType = new TreeMap<>();

    public static AdapterFactory standard() {
        return new AdapterFactory()
                .register("sim", SimAdapter::new)
                .register("lseg", LsegMatchingAdapter::new)
                .register("360t", T360Adapter::new);
    }

    public AdapterFactory register(String type, Function<VenueConfig, VenueAdapter> ctor) {
        byType.put(type, ctor);
        return this;
    }

    public VenueAdapter create(VenueConfig config) {
        String type = VenueConfigs.adapterType(config);
        Function<VenueConfig, VenueAdapter> ctor = byType.get(type);
        if (ctor == null) {
            throw new IllegalArgumentException(config.name() + ": no adapter of type '" + type + "', known " + byType.keySet());
        }
        return ctor.apply(config);
    }
}
