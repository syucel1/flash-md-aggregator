package com.turing.md.common;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Venue id &lt;-&gt; name mapping, loaded once from config. Ids are small positive shorts and
 * are part of the persisted message format, so they must never be re-used for a different venue.
 */
public final class VenueRegistry {

    private static final int MAX_VENUES = 256;

    private final String[] names = new String[MAX_VENUES];
    private final List<Integer> ids = new ArrayList<>();

    public VenueRegistry register(int venueId, String name) {
        if (venueId <= 0 || venueId >= MAX_VENUES) {
            throw new IllegalArgumentException("venueId must be 1.." + (MAX_VENUES - 1) + ": " + venueId);
        }
        if (names[venueId] != null && !names[venueId].equals(name)) {
            throw new IllegalStateException("venue " + venueId + " already registered as " + names[venueId]);
        }
        for (int id : ids) {
            if (names[id].equalsIgnoreCase(name) && id != venueId) {
                throw new IllegalStateException("venue name " + name + " already used by id " + id);
            }
        }
        if (names[venueId] == null) {
            ids.add(venueId);
        }
        names[venueId] = name;
        return this;
    }

    public String name(int venueId) {
        String n = venueId > 0 && venueId < MAX_VENUES ? names[venueId] : null;
        return n != null ? n : "venue#" + venueId;
    }

    public int idOf(String name) {
        for (int id : ids) {
            if (names[id].equalsIgnoreCase(name)) {
                return id;
            }
        }
        throw new IllegalArgumentException("unknown venue " + name);
    }

    public boolean isRegistered(int venueId) {
        return venueId > 0 && venueId < MAX_VENUES && names[venueId] != null;
    }

    public List<Integer> ids() {
        return Collections.unmodifiableList(ids);
    }
}
