package com.flash.md.transport.inmem;

import com.flash.md.testsupport.TransportContract;
import com.flash.md.transport.MdTransport;

class InMemoryTransportTest extends TransportContract {

    @Override
    protected MdTransport create() {
        return new InMemoryTransport();
    }

    @Override
    protected MdTransport reopen(MdTransport current) {
        return current;
    }
}
