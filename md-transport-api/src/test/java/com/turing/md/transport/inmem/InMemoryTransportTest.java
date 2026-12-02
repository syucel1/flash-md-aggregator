package com.turing.md.transport.inmem;

import com.turing.md.testsupport.TransportContract;
import com.turing.md.transport.MdTransport;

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
