package com.turing.md.transport;

import com.turing.md.schema.MdMessage;

@FunctionalInterface
public interface MdMessageHandler {

    /**
     * Called for each message. {@code msg} is a pooled flyweight owned by the subscription: it is
     * only valid until this method returns.
     */
    void onMessage(MdMessage msg, long position);
}
