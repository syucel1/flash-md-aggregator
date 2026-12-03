package com.turing.md.common.config;

import com.turing.md.common.Firmness;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.common.VenueRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Venues and sources from the {@code venues:} section. Shared by every process so they all agree
 * on ids (ids are persisted in the queues; never renumber).
 *
 * <pre>
 * venues:
 *   - id: 2
 *     name: 360T
 *     symbolFormat: PLAIN        # read by the normaliser
 *     sizeMultiplier: 1000000    # read by the normaliser
 *     sources:
 *       - name: 360T:BankA
 *         lp: BankA              # LP name as the venue sends it, omit for the venue itself
 *         lpSlot: 1
 *         lpId: 7                # same bank on another venue = same lpId
 *         liquidity: FULL_AMOUNT
 *         firmness: LAST_LOOK
 *         priority: 5
 *         staleAfterMs: 2000
 * </pre>
 */
public final class SourcesConfig {

    /** One source plus the LP name the venue uses for it (empty for the venue level source). */
    public record SourceEntry(SourceInfo info, String lpName) {
    }

    /** One venue's section. */
    public record VenueEntry(int id, String name, ConfigNode node, List<SourceEntry> sources) {
    }

    private final VenueRegistry venues = new VenueRegistry();
    private final SourceRegistry sources = new SourceRegistry();
    private final List<VenueEntry> entries = new ArrayList<>();

    private SourcesConfig() {
    }

    public static SourcesConfig from(ConfigNode root) {
        SourcesConfig c = new SourcesConfig();
        List<ConfigNode> vs = root.require("venues").list();
        if (vs.isEmpty()) {
            throw new ConfigException(root.get("venues").path() + ": at least one venue required");
        }
        for (ConfigNode v : vs) {
            int id = v.require("id").asInt();
            String name = v.require("name").asString();
            if (id <= 0 || id > 255) {
                throw new ConfigException(v.get("id").path() + ": venue id must be 1..255");
            }
            c.venues.register(id, name);
            List<SourceEntry> srcs = new ArrayList<>();
            List<ConfigNode> sourceNodes = v.get("sources").list();
            if (sourceNodes.isEmpty()) {
                // a plain CLOB: one source, the venue itself, with defaults
                srcs.add(c.add(new SourceInfo(SourceIds.venueOnly(id), name, 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 0, 2_000), ""));
            }
            for (ConfigNode s : sourceNodes) {
                int slot = s.get("lpSlot").asInt(0);
                String lp = s.get("lp").asString("");
                if (slot == 0 && !lp.isEmpty()) {
                    throw new ConfigException(s.get("lpSlot").path() + ": an LP stream needs lpSlot >= 1 (0 is the venue itself)");
                }
                SourceInfo info = new SourceInfo(SourceIds.of(id, slot), s.get("name").asString(slot == 0 ? name : name + ":" + lp),
                        s.get("lpId").asInt(0),
                        s.get("liquidity").asEnum(LiquidityType.class, LiquidityType.SWEEPABLE),
                        s.get("firmness").asEnum(Firmness.class, Firmness.FIRM),
                        s.get("priority").asInt(0),
                        s.get("staleAfterMs").asLong(2_000));
                srcs.add(c.add(info, lp));
            }
            c.entries.add(new VenueEntry(id, name, v, Collections.unmodifiableList(srcs)));
        }
        return c;
    }

    private SourceEntry add(SourceInfo info, String lp) {
        try {
            sources.add(info);
        } catch (IllegalStateException e) {
            throw new ConfigException("duplicate source " + info.name() + ": " + e.getMessage());
        }
        return new SourceEntry(info, lp);
    }

    public VenueRegistry venues() {
        return venues;
    }

    public SourceRegistry sources() {
        return sources;
    }

    public List<VenueEntry> venueEntries() {
        return Collections.unmodifiableList(entries);
    }

    public VenueEntry venue(String name) {
        for (VenueEntry e : entries) {
            if (e.name().equalsIgnoreCase(name)) {
                return e;
            }
        }
        throw new ConfigException("unknown venue '" + name + "'");
    }
}
