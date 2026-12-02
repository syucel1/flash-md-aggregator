package com.turing.md.common.collections;

@FunctionalInterface
public interface LongLongConsumer {
    void accept(long key, long value);
}
