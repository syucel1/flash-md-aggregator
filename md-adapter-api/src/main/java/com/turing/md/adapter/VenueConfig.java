package com.turing.md.adapter;

import java.util.Map;

/**
 * Static venue configuration. Venue specific extras (FIX dialect switches, credentials refs)
 * go in {@code properties}; credentials themselves come from the secrets manager, never from here.
 */
public record VenueConfig(int venueId, String name, String host, int port, String senderCompId, String targetCompId,
                          int heartbeatSeconds, Map<String, String> properties) {

    public VenueConfig {
        if (venueId <= 0) {
            throw new IllegalArgumentException("venueId must be > 0");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name required");
        }
        if (heartbeatSeconds <= 0) {
            heartbeatSeconds = 30;
        }
        properties = properties == null ? Map.of() : Map.copyOf(properties);
    }

    public String property(String key, String def) {
        return properties.getOrDefault(key, def);
    }

    public int intProperty(String key, int def) {
        String v = properties.get(key);
        return v == null ? def : Integer.parseInt(v.trim());
    }

    public boolean boolProperty(String key, boolean def) {
        String v = properties.get(key);
        return v == null ? def : Boolean.parseBoolean(v.trim());
    }
}
