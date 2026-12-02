package com.turing.md.adapter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Resolves credentials referenced from venue config. Config never holds a secret itself, only a
 * reference to where it lives:
 *
 * <pre>
 *   passwordRef: env:LSEG_FIX_PASSWORD        # environment variable
 *   passwordRef: file:/run/secrets/lseg_pw    # file (k8s / docker secret mount), trailing newline trimmed
 *   username: TURING01                        # non-secret values may be plain
 * </pre>
 *
 * A vault integration slots in as another scheme later; adapters only see {@link #resolve}.
 */
public final class Secrets {

    private final Function<String, String> env;
    private final Function<Path, String> files;

    public Secrets(Function<String, String> env, Function<Path, String> files) {
        this.env = env;
        this.files = files;
    }

    public static Secrets system() {
        return new Secrets(System::getenv, Secrets::readTrimmed);
    }

    /** For tests: env from a map, no files. */
    public static Secrets of(Map<String, String> env) {
        return new Secrets(env::get, p -> null);
    }

    /**
     * Value for {@code key} from the venue properties: {@code <key>Ref} is resolved as a reference,
     * otherwise {@code <key>} is taken literally. Empty when neither is set or the reference resolves to nothing.
     */
    public Optional<String> resolve(VenueConfig config, String key) {
        String ref = config.property(key + "Ref", null);
        if (ref != null) {
            return Optional.ofNullable(dereference(ref)).filter(s -> !s.isEmpty());
        }
        return Optional.ofNullable(config.property(key, null)).filter(s -> !s.isEmpty());
    }

    public String require(VenueConfig config, String key) {
        return resolve(config, key).orElseThrow(() -> new IllegalStateException(
                config.name() + ": no value for '" + key + "' (set " + key + " or " + key + "Ref)"));
    }

    /** Resolves a reference ("env:NAME", "file:/path") directly; null if it points at nothing. */
    public String lookup(String ref) {
        return dereference(ref);
    }

    String dereference(String ref) {
        int colon = ref.indexOf(':');
        if (colon <= 0) {
            throw new IllegalArgumentException("secret reference needs a scheme (env: or file:), got '" + ref + "'");
        }
        String scheme = ref.substring(0, colon);
        String where = ref.substring(colon + 1);
        switch (scheme) {
            case "env":
                return env.apply(where);
            case "file":
                return files.apply(Path.of(where));
            default:
                throw new IllegalArgumentException("unknown secret scheme '" + scheme + "'");
        }
    }

    private static String readTrimmed(Path p) {
        try {
            return Files.readString(p).strip();
        } catch (IOException e) {
            return null;
        }
    }

    /** For logs: first char and length only. */
    public static String mask(String secret) {
        if (secret == null || secret.isEmpty()) {
            return "<none>";
        }
        return secret.charAt(0) + "***(" + secret.length() + ")";
    }
}
