package com.turing.md.adapter.fix.view;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Plain tag=value FIX message (SOH or '|' separated), parsed against a {@link GroupDictionary}.
 * For tests, recorded-message tooling and replaying venue logs. Not for the live path.
 */
public final class TagValueMessage implements FixView {

    private static final DateTimeFormatter SENDING_TIME_MS = DateTimeFormatter.ofPattern("yyyyMMdd-HH:mm:ss.SSS");
    private static final DateTimeFormatter SENDING_TIME_S = DateTimeFormatter.ofPattern("yyyyMMdd-HH:mm:ss");

    private final Map<Integer, String> fields = new HashMap<>();
    private final Map<Integer, List<TagValueMessage>> groups = new HashMap<>();

    private record Field(int tag, String value) {
    }

    /** Parses {@code text}; the snapshot (W) or incremental (X) layout of NoMDEntries is picked from 35. */
    public static TagValueMessage parse(String text) {
        List<Field> flat = split(text);
        String msgType = null;
        for (Field f : flat) {
            if (f.tag() == 35) {
                msgType = f.value();
                break;
            }
        }
        GroupDictionary dict = "W".equals(msgType) ? GroupDictionary.fix44SnapshotGroups() : GroupDictionary.fix44MarketData();
        return parse(flat, dict);
    }

    public static TagValueMessage parse(String text, GroupDictionary dict) {
        return parse(split(text), dict);
    }

    private static TagValueMessage parse(List<Field> flat, GroupDictionary dict) {
        TagValueMessage m = new TagValueMessage();
        int end = m.read(flat, 0, null, dict);
        if (end != flat.size()) {
            throw new IllegalArgumentException("unparsed field " + flat.get(end).tag() + " at position " + end);
        }
        return m;
    }

    private static List<Field> split(String text) {
        List<Field> out = new ArrayList<>();
        for (String part : text.split("[\u0001|]")) {
            if (part.isEmpty()) {
                continue;
            }
            int eq = part.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("bad field '" + part + "'");
            }
            out.add(new Field(Integer.parseInt(part.substring(0, eq)), part.substring(eq + 1)));
        }
        return out;
    }

    /** Reads fields starting at {@code i} until one isn't allowed in this scope; returns the next index. */
    private int read(List<Field> flat, int i, GroupDictionary.Group scope, GroupDictionary dict) {
        boolean first = true;
        while (i < flat.size()) {
            Field f = flat.get(i);
            if (scope != null) {
                if (!scope.members().contains(f.tag())) {
                    return i;
                }
                if (!first && f.tag() == scope.delimiter()) {
                    return i; // next instance
                }
            }
            first = false;
            GroupDictionary.Group g = dict.group(f.tag());
            if (g != null) {
                int count = Integer.parseInt(f.value());
                fields.put(f.tag(), f.value());
                i++;
                List<TagValueMessage> instances = new ArrayList<>(count);
                for (int k = 0; k < count; k++) {
                    if (i >= flat.size() || flat.get(i).tag() != g.delimiter()) {
                        throw new IllegalArgumentException("group " + g.countTag() + " instance " + k + " must start with tag " + g.delimiter());
                    }
                    TagValueMessage child = new TagValueMessage();
                    i = child.read(flat, i, g, dict);
                    instances.add(child);
                }
                groups.put(g.countTag(), instances);
                continue;
            }
            fields.put(f.tag(), f.value());
            i++;
        }
        return i;
    }

    @Override
    public String msgType() {
        return getString(35, "");
    }

    @Override
    public boolean isSet(int tag) {
        return fields.containsKey(tag);
    }

    @Override
    public String getString(int tag) {
        String v = fields.get(tag);
        if (v == null) {
            throw new FixFieldMissing(tag);
        }
        return v;
    }

    @Override
    public int msgSeqNum() {
        return getInt(34, 0);
    }

    @Override
    public long sendingTimeNanos() {
        if (!isSet(52)) {
            return 0;
        }
        String s = getString(52);
        try {
            LocalDateTime t = LocalDateTime.parse(s, s.length() > 17 ? SENDING_TIME_MS : SENDING_TIME_S);
            return t.toEpochSecond(ZoneOffset.UTC) * 1_000_000_000L + t.getNano();
        } catch (DateTimeParseException e) {
            return 0;
        }
    }

    @Override
    public int groupCount(int countTag) {
        List<TagValueMessage> g = groups.get(countTag);
        return g == null ? 0 : g.size();
    }

    @Override
    public FixView group(int countTag, int index) {
        List<TagValueMessage> g = groups.get(countTag);
        if (g == null || index >= g.size()) {
            throw new FixFieldMissing(countTag, "no group instance " + index);
        }
        return g.get(index);
    }
}
