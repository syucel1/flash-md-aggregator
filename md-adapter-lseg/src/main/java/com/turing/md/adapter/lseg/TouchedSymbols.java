package com.turing.md.adapter.lseg;

import com.turing.md.adapter.fix.view.FixView;

import java.util.function.Consumer;

/** Which symbols a W / X message updated, for the silence watchdog. Symbol carries over in X like the decoder. */
final class TouchedSymbols {

    private static final int SYMBOL = 55;
    private static final int NO_MD_ENTRIES = 268;

    private TouchedSymbols() {
    }

    static int forEach(FixView msg, Consumer<String> out) {
        if (msg.isSet(SYMBOL)) {
            out.accept(msg.getString(SYMBOL));
            return 1;
        }
        int n = msg.groupCount(NO_MD_ENTRIES);
        String prev = null;
        int count = 0;
        for (int i = 0; i < n; i++) {
            FixView g = msg.group(NO_MD_ENTRIES, i);
            String s = g.getString(SYMBOL, prev);
            if (s != null && !s.equals(prev)) {
                out.accept(s);
                count++;
                prev = s;
            }
        }
        return count;
    }
}
