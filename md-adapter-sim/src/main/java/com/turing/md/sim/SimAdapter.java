package com.turing.md.sim;

import com.turing.md.adapter.VenueConfig;
import com.turing.md.adapter.fix.AbstractFixMdAdapter;

/** Adapter for the simulator. Plain FIX 4.4, so nothing to customise. */
public final class SimAdapter extends AbstractFixMdAdapter {

    public SimAdapter(VenueConfig config) {
        super(config);
    }
}
