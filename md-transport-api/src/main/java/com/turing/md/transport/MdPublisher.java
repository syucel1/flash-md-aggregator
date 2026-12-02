package com.turing.md.transport;

import com.turing.md.schema.MdMessage;

/** Single-threaded writer for one stream. */
public interface MdPublisher extends AutoCloseable {

    String stream();

    /** Appends {@code msg} and returns its position. The message can be reused right after. */
    long publish(MdMessage msg);

    /** Position of the last message published by this publisher, or -1. */
    long lastPosition();

    @Override
    void close();
}
