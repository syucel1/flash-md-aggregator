package com.turing.md.transport.chronicle;

import com.turing.md.testsupport.TestDirs;
import com.turing.md.testsupport.TransportContract;
import com.turing.md.transport.MdTransport;
import org.junit.jupiter.api.AfterEach;

import java.nio.file.Path;

class ChronicleTransportTest extends TransportContract {

    private Path dir;

    @Override
    protected MdTransport create() {
        dir = TestDirs.newTempDir("cq-contract");
        return new ChronicleTransport(ChronicleConfig.daily(dir));
    }

    @Override
    protected MdTransport reopen(MdTransport current) {
        current.close();
        return new ChronicleTransport(ChronicleConfig.daily(dir));
    }

    @AfterEach
    void cleanUp() {
        TestDirs.deleteQuietly(dir);
    }
}
