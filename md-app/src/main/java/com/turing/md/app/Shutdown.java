package com.turing.md.app;

import com.turing.md.transport.PollLoop;
import org.slf4j.Logger;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Blocks the main thread until SIGTERM / Ctrl-C or the loop dies, logging stats periodically. */
final class Shutdown {

    private Shutdown() {
    }

    static void awaitWithStats(PollLoop loop, long statsMillis, Supplier<String> stats, Logger log) throws InterruptedException {
        CountDownLatch stop = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(stop::countDown, "shutdown"));
        while (!stop.await(statsMillis, TimeUnit.MILLISECONDS)) {
            if (!loop.isRunning()) {
                log.error("poll loop died", loop.failure());
                throw new IllegalStateException("poll loop died", loop.failure());
            }
            log.info("stats: {}", stats.get());
        }
        log.info("shutting down, final stats: {}", stats.get());
    }
}
