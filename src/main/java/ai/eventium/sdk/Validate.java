package ai.eventium.sdk;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Client-side validation, kept to what is cheap and certain.
 *
 * <p>A required argument that is empty, an enum the contract closes, a path
 * segment that would change which resource is addressed. Anything the server
 * decides — entitlement, quota, whether a workspace exists — is left to the
 * server, because a client that guesses at those will eventually refuse a call
 * the server would have allowed.
 *
 * <p>Failures are {@link IllegalArgumentException}, thrown before a request is
 * sent: an empty required field is always the caller's bug, and a round trip
 * to learn that wastes a request and, on a rate-limited key, part of a budget.
 */
final class Validate {

    private Validate() {
    }

    static String text(String value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " is required");
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be empty");
        }
        return trimmed;
    }

    static String uuid(String value, String name) {
        String trimmed = text(value, name);
        try {
            UUID.fromString(trimmed);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    name + " must be a UUID, received \"" + trimmed + "\"");
        }
        return trimmed;
    }

    /**
     * Percent-encode one path segment.
     *
     * <p>Hand-rolled rather than {@code URLEncoder}, which does <em>form</em>
     * encoding: it turns a space into {@code +}, which is wrong inside a path,
     * and leaves {@code /} alone, which is the whole point of escaping here.
     */
    static String pathSegment(String value, String name) {
        String trimmed = text(value, name);
        StringBuilder out = new StringBuilder();
        for (byte b : trimmed.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            boolean unreserved = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '.' || c == '_' || c == '~';
            if (unreserved) {
                out.append((char) c);
            } else {
                out.append('%').append(String.format(Locale.ROOT, "%02X", c));
            }
        }
        return out.toString();
    }

    static List<String> strings(List<String> values, String name) {
        if (values == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            out.add(text(values.get(i), name + "[" + i + "]"));
        }
        return List.copyOf(out);
    }

    /**
     * A non-empty map, forwarded unchanged.
     *
     * <p>Used where the contract publishes no request schema. Refusing an
     * empty body is the one rule that is safe to apply without one; inventing
     * field names is not.
     */
    static Map<String, Object> mapping(Map<String, Object> value, String name) {
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException(name + " must be a non-empty map");
        }
        return Json.immutable(value);
    }
}
