package com.turing.md.schema;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Keeps md-messages.schema and the Java classes honest with each other. */
class SchemaFileTest {

    private static final Pattern MESSAGE = Pattern.compile("^message\\s+(\\w+)\\s+id=(\\d+)\\s+version=(\\d+)");

    @Test
    void everyDocumentedMessageExistsWithSameIdNameAndVersion() throws IOException {
        Map<Integer, String> documented = new HashMap<>();
        Map<Integer, Integer> versions = new HashMap<>();
        try (InputStream is = getClass().getResourceAsStream("/schema/md-messages.schema")) {
            assertNotNull(is, "schema file on classpath");
            BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                Matcher m = MESSAGE.matcher(line);
                if (m.find()) {
                    int id = Integer.parseInt(m.group(2));
                    assertTrue(documented.put(id, m.group(1)) == null, "duplicate id " + id + " in schema file");
                    versions.put(id, Integer.parseInt(m.group(3)));
                }
            }
        }
        MessagePool pool = new MessagePool();
        int known = 0;
        for (int id = 0; id <= MessageTypes.MAX_TYPE_ID; id++) {
            if (pool.isKnown(id)) {
                known++;
                MdMessage m = pool.instance(id);
                assertEquals(m.getClass().getSimpleName(), documented.get(id), "schema name for id " + id);
                assertEquals(MessageTypes.name(id), documented.get(id), "MessageTypes.name for id " + id);
                assertEquals(m.schemaVersion(), (int) versions.get(id), "version of " + documented.get(id));
            }
        }
        assertEquals(documented.size(), known, "schema file and MessagePool list the same messages");
    }
}
