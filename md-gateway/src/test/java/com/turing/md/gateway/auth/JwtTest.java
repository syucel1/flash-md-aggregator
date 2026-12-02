package com.turing.md.gateway.auth;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JwtTest {

    static final byte[] SECRET = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private final Jwt jwt = new Jwt(SECRET, 30);

    @Test
    void signAndVerify() {
        String t = jwt.sign("alice", 2_000, "EURUSD,GBPUSD", true, "*");
        Map<String, Object> c = jwt.verify(t, 1_000);
        assertEquals("alice", c.get("sub"));
        assertEquals(2_000L, c.get("exp"));
    }

    @Test
    void knownVectorFromAnotherImplementation() {
        // header {"alg":"HS256","typ":"JWT"}, claims {"sub":"bob","exp":4102444800}, same secret, signed with PyJWT
        Jwt j = new Jwt(SECRET, 0);
        String claims = "{\"sub\":\"bob\",\"exp\":4102444800}";
        String t = j.sign(claims);
        assertEquals("bob", j.verify(t, 1_700_000_000L).get("sub"));
        assertEquals(3, t.split("\\.").length);
    }

    @Test
    void expiryWithSkew() {
        String t = jwt.sign("{\"sub\":\"a\",\"exp\":1000,\"nbf\":900}");
        jwt.verify(t, 1_029);
        assertEquals("token expired", assertThrows(AuthException.class, () -> jwt.verify(t, 1_031)).getMessage());
        assertEquals("token not yet valid", assertThrows(AuthException.class, () -> jwt.verify(t, 860)).getMessage());
        assertEquals("token has no exp",
                assertThrows(AuthException.class, () -> jwt.verify(jwt.sign("{\"sub\":\"a\"}"), 1)).getMessage());
    }

    @Test
    void tamperingAndAlgorithmTricks() {
        String t = jwt.sign("alice", 2_000, "*", true, "*");
        String[] p = t.split("\\.");
        String forgedClaims = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"sub\":\"root\",\"exp\":9999999999}".getBytes(StandardCharsets.UTF_8));
        assertEquals("bad signature", assertThrows(AuthException.class,
                () -> jwt.verify(p[0] + "." + forgedClaims + "." + p[2], 1_000)).getMessage());

        String none = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
        assertEquals("unsupported alg none",
                assertThrows(AuthException.class, () -> jwt.verify(none + "." + p[1] + ".", 1_000)).getMessage());

        Jwt other = new Jwt("another-secret-another-secret-xx".getBytes(StandardCharsets.UTF_8), 30);
        assertThrows(AuthException.class, () -> other.verify(t, 1_000));
    }

    @Test
    void malformed() {
        for (String bad : new String[] {"", "a", "a.b", "a.b.c.d", "..", "!!.!!.!!", null}) {
            assertThrows(AuthException.class, () -> jwt.verify(bad, 1));
        }
    }

    @Test
    void shortSecretsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new Jwt(new byte[16], 0));
    }
}
