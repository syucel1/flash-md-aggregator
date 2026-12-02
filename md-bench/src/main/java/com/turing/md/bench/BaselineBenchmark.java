package com.turing.md.bench;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;

import java.util.concurrent.TimeUnit;

/**
 * Baseline numbers for the box the benchmarks run on. Every other benchmark in this module
 * should be read relative to these (a nanoTime call costs ~20ns on most of our hardware).
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class BaselineBenchmark {

    private long x = 1;

    @Benchmark
    public long increment() {
        return ++x;
    }

    @Benchmark
    public long nanoTime() {
        return System.nanoTime();
    }
}
