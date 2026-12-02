package com.turing.md.sim;

import com.turing.md.adapter.VenueConfig;

import java.util.Map;
import java.util.concurrent.CountDownLatch;

/**
 * Runs the simulator venue standalone.
 *
 * <pre>
 *   ./gradlew :md-adapter-sim:run --args="--port 9878 --seed 42 --intervalMicros 1000 --gapEvery 0"
 * </pre>
 */
public final class SimVenueMain {

    private SimVenueMain() {
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> a = Args.parse(args);
        int port = Integer.parseInt(a.getOrDefault("port", "9878"));
        VenueConfig cfg = new VenueConfig(99, "SIM", "0.0.0.0", port, "SIMVENUE", "TURINGMD", 30, Map.of());
        try (SimVenue venue = new SimVenue(cfg, Long.parseLong(a.getOrDefault("seed", "42")),
                Integer.parseInt(a.getOrDefault("gapEvery", "0")))) {
            venue.start(Long.parseLong(a.getOrDefault("intervalMicros", "1000")));
            CountDownLatch forever = new CountDownLatch(1);
            Runtime.getRuntime().addShutdownHook(new Thread(forever::countDown));
            forever.await();
        }
    }
}
