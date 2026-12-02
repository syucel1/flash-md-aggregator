package com.turing.md.sim;

import java.math.BigDecimal;

/**
 * A symbol the simulator quotes.
 *
 * @param symbol      venue symbol, e.g. "EUR/USD"
 * @param tickSize    e.g. 0.00001
 * @param startMid    starting mid price
 * @param depth       levels per side
 * @param spreadTicks spread in ticks
 */
public record SimInstrument(String symbol, BigDecimal tickSize, BigDecimal startMid, int depth, int spreadTicks) {

    public long startMidTicks() {
        return startMid.divide(tickSize).longValueExact();
    }

    public BigDecimal price(long ticks) {
        return tickSize.multiply(BigDecimal.valueOf(ticks)).stripTrailingZeros();
    }

    public static SimInstrument eurusd() {
        return new SimInstrument("EUR/USD", new BigDecimal("0.00001"), new BigDecimal("1.05312"), 10, 2);
    }

    public static SimInstrument gbpusd() {
        return new SimInstrument("GBP/USD", new BigDecimal("0.00001"), new BigDecimal("1.27455"), 10, 3);
    }

    public static SimInstrument usdjpy() {
        return new SimInstrument("USD/JPY", new BigDecimal("0.001"), new BigDecimal("151.234"), 10, 2);
    }
}
