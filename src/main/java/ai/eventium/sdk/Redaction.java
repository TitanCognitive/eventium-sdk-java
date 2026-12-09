package ai.eventium.sdk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Secret redaction for logs, {@code toString()} and exception text.
 *
 * <p>A secret is redacted <em>by where it appears</em>, not by trying to
 * recognise it: an allow-list of header and body field names is a fixed,
 * auditable set, whereas a pattern that tries to spot "things that look like
 * keys" fails open the first time a format changes.
 *
 * <p>The name lists are deliberately identical to the Python and TypeScript
 * SDKs', so a value redacted in one language is redacted in all three.
 */
final class Redaction {

    static final String REDACTED = "[REDACTED]";

    /** Header names whose value is a credential. Compared lower-case. */
    static final Set<String> SECRET_HEADERS = Set.of(
            "authorization",
            "x-api-key",
            "x-sandbox-secret",
            "cookie",
            "set-cookie",
            "x-csrf-token",
            "proxy-authorization");

    /** Body keys whose value is a credential or a bearer-equivalent. */
    static final Set<String> SECRET_BODY_KEYS = Set.of(
            "key",
            "api_key",
            "apikey",
            "secret",
            "client_secret",
            "signing_secret",
            "password",
            "new_password",
            "token",
            "access_token",
            "refresh_token",
            "id_token",
            "authorization",
            "session");

    private static final int MAX_DEPTH = 6;

    private Redaction() {
    }

    /**
     * Render a known credential as a short, non-reusable fingerprint.
     *
     * <p>{@code evk_live_abcdef…} becomes {@code evk_...[redacted, len=24]}.
     * The length is kept because "the key I configured is 0 characters long"
     * is the single most common cause of a 401, and it cannot be read off a
     * fully blanked value.
     */
    static String mask(Object value) {
        if (value == null) {
            return REDACTED;
        }
        String text = String.valueOf(value);
        if (text.isEmpty()) {
            return "[empty]";
        }
        int keep = 4;
        if (text.length() > keep) {
            return text.substring(0, keep) + "...[redacted, len=" + text.length() + "]";
        }
        return "[redacted, len=" + text.length() + "]";
    }

    /** Copy {@code headers} with every credential-bearing value replaced. */
    static Map<String, String> headers(Map<String, String> headers) {
        Map<String, String> out = new LinkedHashMap<>();
        if (headers == null) {
            return out;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            String name = entry.getKey();
            boolean secret = name != null
                    && SECRET_HEADERS.contains(name.toLowerCase(Locale.ROOT));
            out.put(name, secret ? mask(entry.getValue()) : entry.getValue());
        }
        return out;
    }

    /**
     * Recursively copy {@code value} with credential-bearing fields replaced.
     *
     * <p>Depth is bounded so a self-referential structure cannot turn a log
     * call into a hang, and the bound is reported rather than truncating
     * silently.
     */
    static Object body(Object value) {
        return body(value, 0);
    }

    private static Object body(Object value, int depth) {
        if (depth > MAX_DEPTH) {
            return "[truncated: nesting depth]";
        }
        if (value instanceof Map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                String key = String.valueOf(entry.getKey());
                boolean secret = SECRET_BODY_KEYS.contains(key.toLowerCase(Locale.ROOT));
                out.put(key, secret ? mask(entry.getValue()) : body(entry.getValue(), depth + 1));
            }
            return out;
        }
        if (value instanceof Iterable) {
            List<Object> out = new ArrayList<>();
            for (Object item : (Iterable<?>) value) {
                out.add(body(item, depth + 1));
            }
            return out;
        }
        return value;
    }
}
