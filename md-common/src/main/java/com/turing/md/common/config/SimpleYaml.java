package com.turing.md.common.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parser for the YAML subset our config files use. Not a general YAML parser, on purpose: no
 * anchors, tags, multi-documents or block scalars, so there are no surprises and no dependency.
 *
 * <p>Supported:
 * <ul>
 *   <li>block mappings ({@code key: value}) and block sequences ({@code - item}), nested by indent</li>
 *   <li>sequences of mappings ({@code - name: x} followed by more keys at the item's indent)</li>
 *   <li>flow sequences {@code [a, b, c]} and flow mappings {@code {a: 1, b: 2}} (one level, scalars)</li>
 *   <li>single / double quoted scalars, {@code #} comments, {@code ~}/{@code null}</li>
 * </ul>
 * Scalars stay strings; {@link ConfigNode} converts on access.
 */
public final class SimpleYaml {

    private final List<Line> lines = new ArrayList<>();
    private final String source;
    private int pos;

    private record Line(int number, int indent, String text) {
    }

    private SimpleYaml(String source, String text) {
        this.source = source;
        String[] raw = text.split("\r?\n", -1);
        for (int i = 0; i < raw.length; i++) {
            String l = raw[i];
            if (leadingWhitespace(l).indexOf('\t') >= 0) {
                throw new ConfigException(source + ":" + (i + 1) + ": tabs are not allowed for indentation");
            }
            String noComment = stripComment(l);
            if (noComment.isBlank() || noComment.trim().equals("---")) {
                continue;
            }
            lines.add(new Line(i + 1, indentOf(noComment), noComment.strip()));
        }
    }

    public static ConfigNode parse(String text) {
        return parse("<string>", text);
    }

    public static ConfigNode parse(String sourceName, String text) {
        SimpleYaml y = new SimpleYaml(sourceName, text);
        if (y.lines.isEmpty()) {
            return ConfigNode.root(new LinkedHashMap<String, Object>());
        }
        Object root = y.parseBlock(y.lines.get(0).indent());
        if (y.pos < y.lines.size()) {
            Line l = y.lines.get(y.pos);
            throw new ConfigException(y.source + ":" + l.number() + ": unexpected indentation");
        }
        return ConfigNode.root(root);
    }

    public static ConfigNode load(Path file) {
        try {
            return parse(file.toString(), Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("reading " + file, e);
        }
    }

    private Object parseBlock(int indent) {
        Line first = lines.get(pos);
        if (first.text().startsWith("- ") || first.text().equals("-")) {
            return parseSequence(indent);
        }
        return parseMapping(indent);
    }

    private List<Object> parseSequence(int indent) {
        List<Object> out = new ArrayList<>();
        while (pos < lines.size()) {
            Line l = lines.get(pos);
            if (l.indent() < indent) {
                break;
            }
            if (l.indent() > indent) {
                throw err(l, "unexpected indentation in sequence");
            }
            if (!(l.text().startsWith("- ") || l.text().equals("-"))) {
                break;
            }
            String rest = l.text().equals("-") ? "" : l.text().substring(2).strip();
            pos++;
            if (rest.isEmpty()) {
                out.add(pos < lines.size() && lines.get(pos).indent() > indent ? parseBlock(lines.get(pos).indent()) : null);
            } else if (isKeyValue(rest)) {
                // "- key: value" starts a mapping whose other keys sit at the indent of 'key'
                int itemIndent = indent + l.text().indexOf(rest);
                Map<String, Object> m = new LinkedHashMap<>();
                putKeyValue(m, rest, l, itemIndent);
                while (pos < lines.size() && lines.get(pos).indent() == itemIndent && !lines.get(pos).text().startsWith("- ")) {
                    Line kl = lines.get(pos);
                    pos++;
                    putKeyValue(m, kl.text(), kl, itemIndent);
                }
                out.add(m);
            } else {
                out.add(scalarOrFlow(rest, l));
            }
        }
        return out;
    }

    private Map<String, Object> parseMapping(int indent) {
        Map<String, Object> m = new LinkedHashMap<>();
        while (pos < lines.size()) {
            Line l = lines.get(pos);
            if (l.indent() < indent) {
                break;
            }
            if (l.indent() > indent) {
                throw err(l, "unexpected indentation");
            }
            if (l.text().startsWith("- ")) {
                throw err(l, "sequence item where a key was expected");
            }
            pos++;
            putKeyValue(m, l.text(), l, indent);
        }
        return m;
    }

    private void putKeyValue(Map<String, Object> m, String text, Line l, int indent) {
        int colon = keyColon(text);
        if (colon < 0) {
            throw err(l, "expected 'key: value'");
        }
        String key = unquote(text.substring(0, colon).strip());
        String rest = text.substring(colon + 1).strip();
        if (m.containsKey(key)) {
            throw err(l, "duplicate key '" + key + "'");
        }
        if (!rest.isEmpty()) {
            m.put(key, scalarOrFlow(rest, l));
            return;
        }
        // nested block, or null if nothing deeper follows
        if (pos < lines.size() && lines.get(pos).indent() > indent) {
            m.put(key, parseBlock(lines.get(pos).indent()));
        } else if (pos < lines.size() && lines.get(pos).indent() == indent && lines.get(pos).text().startsWith("- ")) {
            // "key:" followed by a sequence at the same indent, which YAML allows
            m.put(key, parseSequence(indent));
        } else {
            m.put(key, null);
        }
    }

    private Object scalarOrFlow(String s, Line l) {
        if (s.startsWith("[")) {
            if (!s.endsWith("]")) {
                throw err(l, "unterminated flow sequence");
            }
            List<Object> out = new ArrayList<>();
            for (String item : splitFlow(s.substring(1, s.length() - 1), l)) {
                out.add(scalar(item, l));
            }
            return out;
        }
        if (s.startsWith("{")) {
            if (!s.endsWith("}")) {
                throw err(l, "unterminated flow mapping");
            }
            Map<String, Object> out = new LinkedHashMap<>();
            for (String item : splitFlow(s.substring(1, s.length() - 1), l)) {
                int c = keyColon(item);
                if (c < 0) {
                    throw err(l, "expected 'key: value' in flow mapping");
                }
                out.put(unquote(item.substring(0, c).strip()), scalar(item.substring(c + 1).strip(), l));
            }
            return out;
        }
        return scalar(s, l);
    }

    private Object scalar(String s, Line l) {
        if (s.isEmpty() || s.equals("~") || s.equals("null")) {
            return null;
        }
        boolean openDouble = s.startsWith("\"") && (s.length() == 1 || !s.endsWith("\""));
        boolean openSingle = s.startsWith("'") && (s.length() == 1 || !s.endsWith("'"));
        if (openDouble || openSingle) {
            throw err(l, "unterminated quoted string");
        }
        return unquote(s);
    }

    private List<String> splitFlow(String body, Line l) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (quote != 0) {
                cur.append(c);
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
                cur.append(c);
            } else if (c == ',') {
                out.add(cur.toString().strip());
                cur.setLength(0);
            } else if (c == '[' || c == '{') {
                throw err(l, "nested flow collections are not supported");
            } else {
                cur.append(c);
            }
        }
        if (quote != 0) {
            throw err(l, "unterminated quoted string");
        }
        if (!cur.toString().isBlank()) {
            out.add(cur.toString().strip());
        }
        return out;
    }

    private static boolean isKeyValue(String s) {
        return keyColon(s) > 0 && !s.startsWith("[") && !s.startsWith("{");
    }

    /** Index of the ':' that separates key and value (followed by space or end), outside quotes. */
    private static int keyColon(String s) {
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == ':' && (i + 1 == s.length() || s.charAt(i + 1) == ' ')) {
                return i;
            }
        }
        return -1;
    }

    private static String unquote(String s) {
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
            String inner = s.substring(1, s.length() - 1);
            return s.charAt(0) == '"' ? inner.replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\") : inner.replace("''", "'");
        }
        return s;
    }

    private static String stripComment(String l) {
        char quote = 0;
        for (int i = 0; i < l.length(); i++) {
            char c = l.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '#' && (i == 0 || Character.isWhitespace(l.charAt(i - 1)))) {
                return l.substring(0, i);
            }
        }
        return l;
    }

    private static String leadingWhitespace(String l) {
        int i = 0;
        while (i < l.length() && (l.charAt(i) == ' ' || l.charAt(i) == '\t')) {
            i++;
        }
        return l.substring(0, i);
    }

    private static int indentOf(String l) {
        int i = 0;
        while (i < l.length() && l.charAt(i) == ' ') {
            i++;
        }
        return i;
    }

    private ConfigException err(Line l, String msg) {
        return new ConfigException(source + ":" + l.number() + ": " + msg + "  [" + l.text() + "]");
    }
}
