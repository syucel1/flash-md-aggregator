package com.flash.md.common.collections;

@FunctionalInterface
public interface LongObjConsumer<V> {
    void accept(long key, V value);
}
