package com.turing.md.sim;

import java.util.HashMap;
import java.util.Map;

/** "--key value" command line parsing; enough for the tools in this module. */
final class Args {

    private Args() {
    }

    static Map<String, String> parse(String[] args) {
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            String k = args[i];
            if (!k.startsWith("--")) {
                throw new IllegalArgumentException("expected --option, got " + k);
            }
            if (i + 1 >= args.length || args[i + 1].startsWith("--")) {
                out.put(k.substring(2), "true");
            } else {
                out.put(k.substring(2), args[++i]);
            }
        }
        return out;
    }
}
