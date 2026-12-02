package com.turing.md.gateway.auth;

import com.turing.md.gateway.json.JsonException;
import com.turing.md.gateway.json.JsonReader;
import com.turing.md.gateway.json.JsonWriter;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Map;

/**
 * HS256 JSON Web Tokens (RFC 7519), verify side plus a signer for tests and the dev token tool.
 * Only HS256 is accepted: "alg: none" and algorithm confusion are the classic JWT holes and we
 * have no use for anything else (the SSO bridge mints tokens with the shared secret).
 */
public final class Jwt {

    private static final Base64.Decoder B64 = Base64.getUrlDecoder();
    private static final Base64.Encoder B64E = Base64.getUrlEncoder().withoutPadding();

    private final byte[] secret;
    private final long skewSeconds;

    /**
     * @param secret      shared HMAC key, at least 32 bytes
     * @param skewSeconds clock skew tolerated on exp / nbf
     */
    public Jwt(byte[] secret, long skewSeconds) {
        if (secret.length < 32) {
            throw new IllegalArgumentException("HS256 secret must be at least 32 bytes, got " + secret.length);
        }
        this.secret = secret.clone();
        this.skewSeconds = skewSeconds;
    }

    /** Verified claims, or {@link AuthException} saying why not (message safe to log, not the token). */
    public Map<String, Object> verify(String token, long nowEpochSeconds) {
        if (token == null) {
            throw new AuthException("no token");
        }
        int d1 = token.indexOf('.');
        int d2 = d1 < 0 ? -1 : token.indexOf('.', d1 + 1);
        if (d1 <= 0 || d2 <= d1 + 1 || token.indexOf('.', d2 + 1) >= 0) {
            throw new AuthException("malformed token");
        }
        Map<String, Object> header = decodeJson(token.substring(0, d1), "header");
        if (!"HS256".equals(header.get("alg"))) {
            throw new AuthException("unsupported alg " + header.get("alg"));
        }
        Object typ = header.get("typ");
        if (typ != null && !"JWT".equals(typ)) {
            throw new AuthException("unsupported typ " + typ);
        }
        byte[] sig;
        try {
            sig = B64.decode(token.substring(d2 + 1));
        } catch (IllegalArgumentException e) {
            throw new AuthException("malformed signature");
        }
        byte[] expected = hmac(token.substring(0, d2).getBytes(StandardCharsets.US_ASCII));
        if (!MessageDigest.isEqual(sig, expected)) {
            throw new AuthException("bad signature");
        }
        Map<String, Object> claims = decodeJson(token.substring(d1 + 1, d2), "claims");
        Object exp = claims.get("exp");
        if (!(exp instanceof Long)) {
            throw new AuthException("token has no exp");
        }
        if (nowEpochSeconds > (Long) exp + skewSeconds) {
            throw new AuthException("token expired");
        }
        Object nbf = claims.get("nbf");
        if (nbf instanceof Long && nowEpochSeconds + skewSeconds < (Long) nbf) {
            throw new AuthException("token not yet valid");
        }
        return claims;
    }

    /** Signs pre-rendered claims JSON. */
    public String sign(String claimsJson) {
        String head = B64E.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String body = B64E.encodeToString(claimsJson.getBytes(StandardCharsets.UTF_8));
        String signingInput = head + "." + body;
        return signingInput + "." + B64E.encodeToString(hmac(signingInput.getBytes(StandardCharsets.US_ASCII)));
    }

    /** Convenience for dev tokens: sub, exp and an entitlements object. */
    public String sign(String subject, long expEpochSeconds, String pairs, boolean composition, String profiles) {
        JsonWriter w = new JsonWriter().beginObject().field("sub", subject).field("exp", expEpochSeconds);
        w.name("ent").beginObject().field("pairs", pairs).field("composition", composition).field("profiles", profiles)
                .endObject();
        return sign(w.endObject().toString());
    }

    private byte[] hmac(byte[] input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(input);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    private static Map<String, Object> decodeJson(String part, String what) {
        try {
            return JsonReader.parseObject(new String(B64.decode(part), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException | JsonException e) {
            throw new AuthException("malformed " + what);
        }
    }
}
