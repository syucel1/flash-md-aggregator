package com.turing.md.adapter;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretsTest {

    private static VenueConfig venue(Map<String, String> props) {
        return new VenueConfig(1, "LSEG", "h", 1, "S", "T", 30, props);
    }

    @Test
    void referenceWinsOverPlainValue() {
        Secrets s = Secrets.of(Map.of("LSEG_PW", "hunter2"));
        VenueConfig v = venue(Map.of("password", "plain", "passwordRef", "env:LSEG_PW"));
        assertEquals(Optional.of("hunter2"), s.resolve(v, "password"));
    }

    @Test
    void plainValueAndMissing() {
        Secrets s = Secrets.of(Map.of());
        VenueConfig v = venue(Map.of("username", "TURINGMD01"));
        assertEquals("TURINGMD01", s.require(v, "username"));
        assertTrue(s.resolve(v, "password").isEmpty());
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> s.require(v, "password"));
        assertTrue(e.getMessage().contains("passwordRef"));
    }

    @Test
    void unsetEnvironmentVariableIsEmptyNotNull() {
        Secrets s = Secrets.of(Map.of());
        assertTrue(s.resolve(venue(Map.of("passwordRef", "env:NOPE")), "password").isEmpty());
    }

    @Test
    void fileScheme() {
        Secrets s = new Secrets(k -> null, p -> p.equals(Path.of("/run/secrets/pw")) ? "s3cret" : null);
        assertEquals(Optional.of("s3cret"), s.resolve(venue(Map.of("passwordRef", "file:/run/secrets/pw")), "password"));
    }

    @Test
    void badReferences() {
        Secrets s = Secrets.of(Map.of());
        assertThrows(IllegalArgumentException.class, () -> s.resolve(venue(Map.of("passwordRef", "hunter2")), "password"));
        assertThrows(IllegalArgumentException.class, () -> s.resolve(venue(Map.of("passwordRef", "vault:x")), "password"));
    }

    @Test
    void maskNeverShowsTheSecret() {
        assertEquals("h***(7)", Secrets.mask("hunter2"));
        assertEquals("<none>", Secrets.mask(null));
    }
}
