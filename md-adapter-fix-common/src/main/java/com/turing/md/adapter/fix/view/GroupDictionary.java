package com.turing.md.adapter.fix.view;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Repeating group layouts needed to parse tag=value text: count tag -&gt; delimiter tag + member
 * tags. Only what our decoders need, plus whatever a venue adds ({@link #define}).
 */
public final class GroupDictionary {

    /** One group layout. Member tags include the delimiter and any nested group count tags. */
    public record Group(int countTag, int delimiter, Set<Integer> members) {
    }

    private final Map<Integer, Group> groups = new HashMap<>();

    public GroupDictionary define(int countTag, int delimiter, Integer... members) {
        Set<Integer> m = new HashSet<>(Set.of(members));
        m.add(delimiter);
        groups.put(countTag, new Group(countTag, delimiter, Set.copyOf(m)));
        return this;
    }

    public Group group(int countTag) {
        return groups.get(countTag);
    }

    /**
     * FIX 4.4 market data groups: NoMDEntries (268) for W and X, NoMDEntryTypes (267),
     * NoRelatedSym (146), NoPartyIDs (453) nested in entries, NoQuoteEntries (295).
     */
    public static GroupDictionary fix44MarketData() {
        return new GroupDictionary()
                .define(268, 279, 269, 278, 270, 271, 272, 273, 280, 281, 282, 283, 290, 291, 292, 55, 48, 22, 64,
                        83, 126, 276, 277, 286, 287, 299, 336, 346, 453, 1023, 15, 63, 58)
                .define(267, 269)
                .define(146, 55, 48, 22, 64, 63, 167, 460)
                .define(453, 448, 447, 452)
                .define(295, 299, 55, 132, 133, 134, 135, 62, 64, 15);
    }

    /**
     * W uses MDEntryType (269) as the delimiter of NoMDEntries, X uses MDUpdateAction (279).
     * {@link TagValueMessage} picks the right one per message type through this override.
     */
    public static GroupDictionary fix44SnapshotGroups() {
        return fix44MarketData().define(268, 269, 278, 270, 271, 272, 273, 280, 281, 282, 283, 290, 291, 292, 55, 48, 22,
                64, 83, 126, 276, 277, 286, 287, 299, 336, 346, 453, 1023, 15, 63, 58);
    }
}
