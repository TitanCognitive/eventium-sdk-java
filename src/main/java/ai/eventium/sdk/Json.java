package ai.eventium.sdk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A minimal, dependency-free JSON reader and writer.
 *
 * <p><strong>Why this exists rather than a dependency.</strong> Jackson and
 * Gson are among the most common sources of dependency conflict in a Java
 * host application, and an SDK is a library: it does not get to choose the
 * application's JSON stack. Shipping either would mean every user of this
 * client inherits a version constraint they did not ask for, for a contract
 * whose shapes are small and well known.
 *
 * <p><strong>What it deliberately is not.</strong> Not a general-purpose
 * mapper: no reflection, no annotations, no POJO binding. Typed models are
 * built by hand from the {@link Map} this returns, which keeps the mapping
 * visible at the point where the contract is interpreted.
 *
 * <p>Parsing is bounded. A JSON parser reached by network input is
 * security-sensitive, so nesting is capped at {@value #MAX_DEPTH}: without a
 * cap, {@code [[[[…]]]]} is a stack overflow, which in a server is a crash
 * triggered by a response. Values map to {@code Map<String,Object>},
 * {@code List<Object>}, {@link String}, {@link Double}, {@link Long},
 * {@link Boolean} and {@code null}.
 */
final class Json {

    /** Maximum nesting depth accepted while parsing. */
    static final int MAX_DEPTH = 64;

    private Json() {
    }

    /** Thrown for input that is not well-formed JSON. */
    static final class JsonException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        JsonException(String message) {
            super(message);
        }
    }

    // -- reading --------------------------------------------------------

    /** Parse a complete JSON document. */
    static Object parse(String text) {
        if (text == null) {
            throw new JsonException("no JSON to parse");
        }
        Parser parser = new Parser(text);
        parser.skipWhitespace();
        Object value = parser.readValue(0);
        parser.skipWhitespace();
        if (!parser.atEnd()) {
            throw new JsonException("trailing content at offset " + parser.index);
        }
        return value;
    }

    /**
     * Parse a document that must be an object.
     *
     * @throws JsonException when the top level is an array, a scalar or malformed
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> parseObject(String text) {
        Object value = parse(text);
        if (!(value instanceof Map)) {
            throw new JsonException(
                    "expected a JSON object, received "
                            + (value == null ? "null" : value.getClass().getSimpleName()));
        }
        return (Map<String, Object>) value;
    }

    private static final class Parser {
        private final String source;
        private int index;

        Parser(String source) {
            this.source = source;
        }

        boolean atEnd() {
            return index >= source.length();
        }

        void skipWhitespace() {
            while (index < source.length()) {
                char c = source.charAt(index);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    index++;
                } else {
                    break;
                }
            }
        }

        private char peek() {
            if (atEnd()) {
                throw new JsonException("unexpected end of input");
            }
            return source.charAt(index);
        }

        private void expect(char expected) {
            if (atEnd() || source.charAt(index) != expected) {
                throw new JsonException(
                        "expected '" + expected + "' at offset " + index);
            }
            index++;
        }

        Object readValue(int depth) {
            if (depth > MAX_DEPTH) {
                throw new JsonException("JSON nesting deeper than " + MAX_DEPTH);
            }
            skipWhitespace();
            char c = peek();
            switch (c) {
                case '{':
                    return readObject(depth);
                case '[':
                    return readArray(depth);
                case '"':
                    return readString();
                case 't':
                    readLiteral("true");
                    return Boolean.TRUE;
                case 'f':
                    readLiteral("false");
                    return Boolean.FALSE;
                case 'n':
                    readLiteral("null");
                    return null;
                default:
                    return readNumber();
            }
        }

        private Map<String, Object> readObject(int depth) {
            expect('{');
            // Insertion-ordered, so a re-serialised body keeps the gateway's
            // field order and a diff of two payloads stays readable.
            Map<String, Object> out = new LinkedHashMap<>();
            skipWhitespace();
            if (peek() == '}') {
                index++;
                return out;
            }
            while (true) {
                skipWhitespace();
                String key = readString();
                skipWhitespace();
                expect(':');
                out.put(key, readValue(depth + 1));
                skipWhitespace();
                char c = peek();
                if (c == ',') {
                    index++;
                    continue;
                }
                if (c == '}') {
                    index++;
                    return out;
                }
                throw new JsonException("expected ',' or '}' at offset " + index);
            }
        }

        private List<Object> readArray(int depth) {
            expect('[');
            List<Object> out = new ArrayList<>();
            skipWhitespace();
            if (peek() == ']') {
                index++;
                return out;
            }
            while (true) {
                out.add(readValue(depth + 1));
                skipWhitespace();
                char c = peek();
                if (c == ',') {
                    index++;
                    continue;
                }
                if (c == ']') {
                    index++;
                    return out;
                }
                throw new JsonException("expected ',' or ']' at offset " + index);
            }
        }

        private String readString() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (true) {
                if (atEnd()) {
                    throw new JsonException("unterminated string");
                }
                char c = source.charAt(index++);
                if (c == '"') {
                    return out.toString();
                }
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                if (atEnd()) {
                    throw new JsonException("unterminated escape");
                }
                char escape = source.charAt(index++);
                switch (escape) {
                    case '"':
                        out.append('"');
                        break;
                    case '\\':
                        out.append('\\');
                        break;
                    case '/':
                        out.append('/');
                        break;
                    case 'b':
                        out.append('\b');
                        break;
                    case 'f':
                        out.append('\f');
                        break;
                    case 'n':
                        out.append('\n');
                        break;
                    case 'r':
                        out.append('\r');
                        break;
                    case 't':
                        out.append('\t');
                        break;
                    case 'u':
                        if (index + 4 > source.length()) {
                            throw new JsonException("truncated \\u escape");
                        }
                        String hex = source.substring(index, index + 4);
                        index += 4;
                        try {
                            // A lone surrogate is appended as-is: it is what the
                            // server sent, and rejecting it would fail a whole
                            // response over one character.
                            out.append((char) Integer.parseInt(hex, 16));
                        } catch (NumberFormatException e) {
                            throw new JsonException("invalid \\u escape: " + hex);
                        }
                        break;
                    default:
                        throw new JsonException("invalid escape: \\" + escape);
                }
            }
        }

        private void readLiteral(String literal) {
            if (!source.startsWith(literal, index)) {
                throw new JsonException("invalid literal at offset " + index);
            }
            index += literal.length();
        }

        private Object readNumber() {
            int start = index;
            if (!atEnd() && source.charAt(index) == '-') {
                index++;
            }
            boolean integral = true;
            while (!atEnd()) {
                char c = source.charAt(index);
                if (c >= '0' && c <= '9') {
                    index++;
                } else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                    integral = false;
                    index++;
                } else {
                    break;
                }
            }
            String text = source.substring(start, index);
            if (text.isEmpty() || text.equals("-")) {
                throw new JsonException("invalid number at offset " + start);
            }
            try {
                // Integral values stay Long so an id or a sequence number does
                // not come back as 1.0 and print as "1.0".
                return integral ? (Object) Long.valueOf(text) : (Object) Double.valueOf(text);
            } catch (NumberFormatException e) {
                if (integral) {
                    // Beyond long range: keep it as a double rather than fail.
                    try {
                        return Double.valueOf(text);
                    } catch (NumberFormatException ignored) {
                        throw new JsonException("invalid number: " + text);
                    }
                }
                throw new JsonException("invalid number: " + text);
            }
        }
    }

    // -- writing --------------------------------------------------------

    /** Serialise a value built from maps, lists, strings, numbers and booleans. */
    static String write(Object value) {
        StringBuilder out = new StringBuilder();
        writeValue(value, out, 0);
        return out.toString();
    }

    private static void writeValue(Object value, StringBuilder out, int depth) {
        if (depth > MAX_DEPTH) {
            throw new JsonException("value nested deeper than " + MAX_DEPTH);
        }
        if (value == null) {
            out.append("null");
        } else if (value instanceof String) {
            writeString((String) value, out);
        } else if (value instanceof Boolean) {
            out.append(value.toString());
        } else if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                // JSON has no NaN or Infinity, and emitting the token would
                // produce a body the gateway cannot parse.
                throw new JsonException("cannot serialise a non-finite number");
            }
            out.append(value.toString());
        } else if (value instanceof Number) {
            out.append(value.toString());
        } else if (value instanceof Map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeString(String.valueOf(entry.getKey()), out);
                out.append(':');
                writeValue(entry.getValue(), out, depth + 1);
            }
            out.append('}');
        } else if (value instanceof Iterable) {
            out.append('[');
            boolean first = true;
            for (Object item : (Iterable<?>) value) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeValue(item, out, depth + 1);
            }
            out.append(']');
        } else {
            throw new JsonException(
                    "cannot serialise " + value.getClass().getName()
                            + "; pass maps, lists and scalars");
        }
    }

    private static void writeString(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"':
                    out.append("\\\"");
                    break;
                case '\\':
                    out.append("\\\\");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                case '\b':
                    out.append("\\b");
                    break;
                case '\f':
                    out.append("\\f");
                    break;
                default:
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                    break;
            }
        }
        out.append('"');
    }

    /**
     * An unmodifiable snapshot that tolerates null values.
     *
     * <p>{@code Map.copyOf} throws on a null value, and a JSON {@code null} is
     * legal throughout this contract — {@code "title": null} is in the thread
     * schema. Using {@code Map.copyOf} on a decoded response is therefore an
     * NPE waiting for the first nullable field to arrive.
     */
    static Map<String, Object> immutable(Map<String, Object> source) {
        if (source == null) {
            return Collections.emptyMap();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }

    /** An unmodifiable list snapshot that tolerates null elements. */
    static <T> List<T> immutableList(List<T> source) {
        if (source == null) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(new ArrayList<>(source));
    }

    // -- typed access ---------------------------------------------------

    /** A string field, or {@code null}. */
    static String string(Map<String, Object> source, String key) {
        Object value = source == null ? null : source.get(key);
        return value instanceof String ? (String) value : null;
    }

    /** A boolean field, or {@code null} when absent or not a boolean. */
    static Boolean bool(Map<String, Object> source, String key) {
        Object value = source == null ? null : source.get(key);
        return value instanceof Boolean ? (Boolean) value : null;
    }

    /** An integral field, or {@code null}. */
    static Long integer(Map<String, Object> source, String key) {
        Object value = source == null ? null : source.get(key);
        if (value instanceof Long) {
            return (Long) value;
        }
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        return null;
    }

    /** A nested object, or an empty map. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Map<String, Object> source, String key) {
        Object value = source == null ? null : source.get(key);
        return value instanceof Map ? (Map<String, Object>) value : Map.of();
    }

    /** A nested array, or an empty list. */
    @SuppressWarnings("unchecked")
    static List<Object> array(Map<String, Object> source, String key) {
        Object value = source == null ? null : source.get(key);
        return value instanceof List ? (List<Object>) value : Collections.emptyList();
    }

    /** A list of strings, skipping any element that is not one. */
    static List<String> strings(Map<String, Object> source, String key) {
        List<String> out = new ArrayList<>();
        for (Object item : array(source, key)) {
            if (item instanceof String) {
                out.add((String) item);
            }
        }
        return immutableList(out);
    }
}
