package com.flash.md.transport;

import com.flash.md.schema.MdMessage;

@FunctionalInterface
public interface MdMessageHandler {

    /**
     * Called for each message. {@code msg} is a pooled flyweight owned by the subscription: it is
     * only valid until this method returns.
     */
    void onMessage(MdMessage msg, long position);
}
