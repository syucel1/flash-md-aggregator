package com.turing.md.common.collections;

import java.util.Arrays;

/** Growable {@code long[]} without boxing. */
public final class LongArrayList {

    private long[] data;
    private int size;

    public LongArrayList() {
        this(16);
    }

    public LongArrayList(int initialCapacity) {
        data = new long[Math.max(4, initialCapacity)];
    }

    public void add(long v) {
        if (size == data.length) {
            data = Arrays.copyOf(data, data.length << 1);
        }
        data[size++] = v;
    }

    public void add(int index, long v) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("index " + index + ", size " + size);
        }
        if (size == data.length) {
            data = Arrays.copyOf(data, data.length << 1);
        }
        System.arraycopy(data, index, data, index + 1, size - index);
        data[index] = v;
        size++;
    }

    public long get(int index) {
        if (index >= size) {
            throw new IndexOutOfBoundsException("index " + index + ", size " + size);
        }
        return data[index];
    }

    public void set(int index, long v) {
        if (index >= size) {
            throw new IndexOutOfBoundsException("index " + index + ", size " + size);
        }
        data[index] = v;
    }

    public long removeAt(int index) {
        long v = get(index);
        System.arraycopy(data, index + 1, data, index, size - index - 1);
        size--;
        return v;
    }

    public int indexOf(long v) {
        for (int i = 0; i < size; i++) {
            if (data[i] == v) {
                return i;
            }
        }
        return -1;
    }

    public boolean contains(long v) {
        return indexOf(v) >= 0;
    }

    public void sort() {
        Arrays.sort(data, 0, size);
    }

    public long[] toArray() {
        return Arrays.copyOf(data, size);
    }

    public void clear() {
        size = 0;
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }
}
