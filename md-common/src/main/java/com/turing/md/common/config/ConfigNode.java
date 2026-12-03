package com.turing.md.common.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only view over parsed config (maps, lists, scalars) with typed getters that fail with the
 * full path of the offending key, e.g. {@code venues[1].sources[0].staleAfterMs: expected a number}.
 * Config errors should be obvious at start-up, not a NullPointerException at the first event.
 */
public final class ConfigNode {

    private final String path;
    private final Object value;

    ConfigNode(String path, Object value) {
        this.path = path;
        this.value = value;
    }

    public static ConfigNode root(Object value) {
        return new ConfigNode("", value);
    }

    public String path() {
        return path.isEmpty() ? "<root>" : path;
    }

    public boolean isMissing() {
        return value == null;
    }

    public boolean isMap() {
        return value instanceof Map;
    }

    public boolean isList() {
        return value instanceof List;
    }

    public boolean has(String key) {
        return isMap() && map().containsKey(key);
    }

    /** Child node; a missing key gives a missing node (check with {@link #isMissing()} or use the defaults). */
    public ConfigNode get(String key) {
        String p = path.isEmpty() ? key : path + "." + key;
        if (value == null) {
            return new ConfigNode(p, null);
        }
        if (!isMap()) {
            throw error("expected a mapping to look up '" + key + "'");
        }
        return new ConfigNode(p, map().get(key));
    }

    public ConfigNode require(String key) {
        ConfigNode n = get(key);
        if (n.isMissing()) {
            throw new ConfigException(n.path() + ": required");
        }
        return n;
    }

    public List<ConfigNode> list() {
        if (value == null) {
            return List.of();
        }
        if (!isList()) {
            throw error("expected a list");
        }
        List<?> raw = (List<?>) value;
        List<ConfigNode> out = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            out.add(new ConfigNode(path + "[" + i + "]", raw.get(i)));
        }
        return out;
    }

    /** Keys of a mapping in file order. */
    public List<String> keys() {
        if (value == null) {
            return List.of();
        }
        if (!isMap()) {
            throw error("expected a mapping");
        }
        return new ArrayList<>(map().keySet());
    }

    public String asString() {
        if (value == null) {
            throw new ConfigException(path() + ": required");
        }
        if (value instanceof Map || value instanceof List) {
            throw error("expected a scalar");
        }
        return value.toString();
    }

    public String asString(String def) {
        return value == null ? def : asString();
    }

    public long asLong() {
        String s = asString().replace("_", "");
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            throw error("expected a whole number, got '" + s + "'");
        }
    }

    public long asLong(long def) {
        return value == null ? def : asLong();
    }

    public int asInt() {
        long v = asLong();
        if (v < Integer.MIN_VALUE || v > Integer.MAX_VALUE) {
            throw error("out of int range: " + v);
        }
        return (int) v;
    }

    public int asInt(int def) {
        return value == null ? def : asInt();
    }

    public boolean asBoolean() {
        String s = asString().toLowerCase();
        switch (s) {
            case "true":
            case "yes":
            case "on":
                return true;
            case "false":
            case "no":
            case "off":
                return false;
            default:
                throw error("expected true/false, got '" + s + "'");
        }
    }

    public boolean asBoolean(boolean def) {
        return value == null ? def : asBoolean();
    }

    public <E extends Enum<E>> E asEnum(Class<E> type) {
        String s = asString().trim().toUpperCase().replace('-', '_');
        try {
            return Enum.valueOf(type, s);
        } catch (IllegalArgumentException e) {
            throw error("expected one of " + java.util.Arrays.toString(type.getEnumConstants()) + ", got '" + s + "'");
        }
    }

    public <E extends Enum<E>> E asEnum(Class<E> type, E def) {
        return value == null ? def : asEnum(type);
    }

    /** A scalar list "a, b, c" or a real list of scalars. */
    public List<String> asStringList() {
        if (value == null) {
            return List.of();
        }
        if (isList()) {
            List<String> out = new ArrayList<>();
            for (ConfigNode n : list()) {
                out.add(n.asString());
            }
            return out;
        }
        List<String> out = new ArrayList<>();
        for (String s : asString().split(",")) {
            if (!s.isBlank()) {
                out.add(s.trim());
            }
        }
        return out;
    }

    /** Mapping of scalars, e.g. {@code priceScales: {USDJPY: 4}}. */
    public Map<String, String> asStringMap() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String k : keys()) {
            out.put(k, get(k).asString());
        }
        return Collections.unmodifiableMap(out);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> map() {
        return (Map<String, Object>) value;
    }

    private ConfigException error(String msg) {
        return new ConfigException(path() + ": " + msg);
    }

    @Override
    public String toString() {
        return path() + "=" + value;
    }
}
