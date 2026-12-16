package com.paymentlens.demo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small dependency-free JSON reader for the Responses API transport. */
public final class SimpleJson {
    private final String input;
    private int pos;

    private SimpleJson(String input) {
        if (input == null || input.length() > 256_000) throw new IllegalArgumentException("JSON size");
        this.input = input;
    }

    public static Object parse(String input) {
        var reader = new SimpleJson(input);
        Object result = reader.value(0);
        reader.space();
        if (reader.pos != reader.input.length()) throw new IllegalArgumentException("Trailing JSON");
        return result;
    }

    private Object value(int depth) {
        if (depth > 32) throw new IllegalArgumentException("JSON nesting");
        space();
        if (pos >= input.length()) throw new IllegalArgumentException("Missing JSON value");
        char next = input.charAt(pos);
        if (next == '"') return string();
        if (next == '{') {
            pos++;
            Map<String,Object> object = new LinkedHashMap<>();
            space();
            if (consume('}')) return object;
            do {
                space();
                String key = string();
                expect(':');
                object.put(key, value(depth + 1));
                space();
                if (consume('}')) return object;
                expect(',');
            } while (true);
        }
        if (next == '[') {
            pos++;
            List<Object> array = new ArrayList<>();
            space();
            if (consume(']')) return array;
            do {
                array.add(value(depth + 1));
                space();
                if (consume(']')) return array;
                expect(',');
            } while (true);
        }
        if (input.startsWith("true",pos)) {pos += 4;return Boolean.TRUE;}
        if (input.startsWith("false",pos)) {pos += 5;return Boolean.FALSE;}
        if (input.startsWith("null",pos)) {pos += 4;return null;}
        int start = pos;
        while (pos < input.length() && "-+0123456789.eE".indexOf(input.charAt(pos)) >= 0) pos++;
        if (pos == start) throw new IllegalArgumentException("Invalid JSON token");
        return Double.parseDouble(input.substring(start,pos));
    }

    private String string() {
        expect('"');
        StringBuilder out = new StringBuilder();
        while (pos < input.length()) {
            char c = input.charAt(pos++);
            if (c == '"') return out.toString();
            if (c == '\\') {
                if (pos >= input.length()) throw new IllegalArgumentException("Escape");
                char escape = input.charAt(pos++);
                switch (escape) {
                    case '"' -> out.append('"');
                    case '\\' -> out.append('\\');
                    case '/' -> out.append('/');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> {
                        if (pos + 4 > input.length()) throw new IllegalArgumentException("Unicode");
                        out.append((char) Integer.parseInt(input.substring(pos,pos+4),16));
                        pos += 4;
                    }
                    default -> throw new IllegalArgumentException("Unknown escape");
                }
            } else {
                if (c < 32) throw new IllegalArgumentException("Control in string");
                out.append(c);
            }
        }
        throw new IllegalArgumentException("Unterminated string");
    }

    private void space() {
        while (pos < input.length() && " \r\n\t".indexOf(input.charAt(pos)) >= 0) pos++;
    }
    private boolean consume(char c) {
        space();
        if (pos < input.length() && input.charAt(pos) == c) {pos++;return true;}
        return false;
    }
    private void expect(char c) {
        if (!consume(c)) throw new IllegalArgumentException("Expected " + c);
    }

    public static String quote(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 32) out.append(String.format("\\u%04x", (int)c));
                    else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }
}
