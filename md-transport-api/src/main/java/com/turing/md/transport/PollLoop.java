package com.turing.md.transport;

import com.turing.md.transport.idle.IdleStrategy;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntSupplier;

/**
 * Runs a unit of work (typically {@code () -> subscription.poll(64)}) on a dedicated thread until
 * stopped. Thread pinning is done by whoever starts the loop (deployment config), not here.
 */
public final class PollLoop implements AutoCloseable {

    private final String name;
    private final IntSupplier work;
    private final IdleStrategy idle;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile Throwable failure;
    private Thread thread;

    public PollLoop(String name, IntSupplier work, IdleStrategy idle) {
        this.name = name;
        this.work = work;
        this.idle = idle;
    }

    public PollLoop start() {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException(name + " already started");
        }
        thread = new Thread(this::run, name);
        thread.setDaemon(true);
        thread.start();
        return this;
    }

    private void run() {
        try {
            while (running.get()) {
                idle.idle(work.getAsInt());
            }
        } catch (Throwable t) {
            failure = t;
            running.set(false);
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    /** Non-null if the loop died with an exception. */
    public Throwable failure() {
        return failure;
    }

    @Override
    public void close() {
        running.set(false);
        if (thread != null) {
            try {
                thread.join(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
