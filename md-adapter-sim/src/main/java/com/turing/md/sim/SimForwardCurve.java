package com.turing.md.sim;

import java.util.HashMap;
import java.util.Map;

/**
 * Made-up but plausible forward points for the simulator: points grow linearly with the days
 * from spot (a flat interest differential), and the bid/ask spread of the points widens with the
 * tenor, like a real bank's pricing. Deterministic: same inputs, same points, so replays of a sim
 * run compare.
 *
 * <p>Everything in ticks of the instrument (EUR/USD 0.00001, USD/JPY 0.001).
 */
public final class SimForwardCurve {

    /** Points for one date, in ticks, already split into bid / ask. */
    public record Points(long bidTicks, long askTicks) {
        public long midTicks() {
            return (bidTicks + askTicks) / 2;
        }
    }

    private final Map<String, Long> ticksPerYear = new HashMap<>();
    private final long baseSpreadTicks;
    private final double spreadTicksPerYear;

    /**
     * @param baseSpreadTicks    points spread right after spot, in ticks
     * @param spreadTicksPerYear extra spread per year of tenor
     */
    public SimForwardCurve(long baseSpreadTicks, double spreadTicksPerYear) {
        this.baseSpreadTicks = baseSpreadTicks;
        this.spreadTicksPerYear = spreadTicksPerYear;
    }

    /** Defaults roughly in line with late 2026: EUR/USD and GBP/USD premium, USD/JPY discount. */
    public static SimForwardCurve defaults() {
        return new SimForwardCurve(2, 30)
                .differential("EUR/USD", 1_500)    // +150 pips a year (ticks of 0.00001)
                .differential("GBP/USD", -400)     // -40 pips a year
                .differential("USD/JPY", -4_200);  // -420 pips a year (ticks of 0.001 = 0.1 pip)
    }

    /** Points per year for a symbol, in ticks; sign is the forward premium (+) or discount (-). */
    public SimForwardCurve differential(String symbol, long ticksPerYear) {
        this.ticksPerYear.put(symbol, ticksPerYear);
        return this;
    }

    public boolean knows(String symbol) {
        return ticksPerYear.containsKey(symbol);
    }

    /**
     * @param daysFromSpot calendar days between spot and the value date; negative for ON / TN,
     *                     where the sign of the points flips as well (pre-spot dates go the other way)
     */
    public Points points(String symbol, int daysFromSpot) {
        Long perYear = ticksPerYear.get(symbol);
        if (perYear == null) {
            throw new IllegalArgumentException("no forward curve for " + symbol);
        }
        long mid = Math.round(perYear * daysFromSpot / 365.0);
        long half = Math.max(1, Math.round((baseSpreadTicks + spreadTicksPerYear * Math.abs(daysFromSpot) / 365.0) / 2.0));
        return new Points(mid - half, mid + half);
    }
}
