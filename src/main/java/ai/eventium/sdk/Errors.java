package ai.eventium.sdk;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Translation of a non-2xx response into a typed exception.
 *
 * <p>The gateway speaks <strong>three</strong> error dialects, and a client
 * that understands only one reports the other two as "unknown error":
 *
 * <ol>
 *   <li>{@code eventium.error.v1} — the canonical envelope
 *       ({@code {"error":{"schema_version","code","message","retryable",
 *       "request_id","details"}}}), emitted by application handlers and the
 *       only one the published contract describes;
 *   <li>a flat {@code {"error":"Invalid API key"}}, emitted by the credential
 *       layer <em>before</em> a handler runs. Observed live on 2026-11-11 for
 *       every 401, and absent from the contract;
 *   <li>the framework's own {@code {"code":405,"message":…}} for a path the
 *       gateway does not route at all.
 * </ol>
 *
 * <p>{@link #fromResponse} normalises all three, so {@code code()} and
 * {@code retryable()} mean the same thing wherever the failure came from —
 * and the same thing they mean in the Python and TypeScript SDKs.
 */
final class Errors {

    private Errors() {
    }

    /**
     * Parse {@code Retry-After}; delta-seconds only.
     *
     * <p>The HTTP-date form is deliberately not honoured: acting on an
     * absolute timestamp means trusting the client clock, and a skewed clock
     * turns a polite wait into either a hot loop or a hang.
     */
    static Double parseRetryAfter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            double value = Double.parseDouble(raw.trim());
            return value < 0 ? null : value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static ApiStatusException fromResponse(
            int status, Map<String, String> headers, String rawBody) {

        ApiStatusException.Builder builder = new ApiStatusException.Builder();
        builder.status = status;
        builder.headers = headers;
        builder.body = rawBody;
        builder.retryable = RetryPolicy.RETRYABLE_STATUSES.contains(status);
        builder.retryableStated = false;
        builder.requestId = header(headers, "x-request-id");
        builder.details = new LinkedHashMap<>();

        Map<String, Object> payload = null;
        if (rawBody != null && !rawBody.isBlank()) {
            try {
                Object parsed = Json.parse(rawBody);
                if (parsed instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> cast = (Map<String, Object>) parsed;
                    payload = cast;
                }
            } catch (Json.JsonException e) {
                // Not JSON. The raw text becomes the message below, which is
                // more useful than reporting a parse failure.
                payload = null;
            }
        }

        String message = "";
        if (payload != null) {
            Object error = payload.get("error");
            if (error instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> envelope = (Map<String, Object>) error;
                builder.code = Json.string(envelope, "code");
                message = orEmpty(Json.string(envelope, "message"));
                Boolean stated = Json.bool(envelope, "retryable");
                if (stated != null) {
                    builder.retryable = stated;
                    builder.retryableStated = true;
                }
                String requestId = Json.string(envelope, "request_id");
                if (requestId != null && !requestId.isEmpty()) {
                    builder.requestId = requestId;
                }
                builder.details = new LinkedHashMap<>(Json.object(envelope, "details"));
                builder.capability = Json.string(envelope, "capability");
            } else if (error instanceof String) {
                // Credential-layer dialect.
                message = (String) error;
            }
            if (message.isEmpty()) {
                for (String key : new String[] {"message", "detail", "error_description"}) {
                    String value = Json.string(payload, key);
                    if (value != null && !value.isEmpty()) {
                        message = value;
                        break;
                    }
                }
            }
            if (builder.code == null || builder.code.isEmpty()) {
                // The framework puts the numeric status in "code"; that is not
                // a machine-readable error code and must not be presented as
                // one, so only a String is accepted here.
                String code = Json.string(payload, "code");
                if (code != null && !code.isEmpty()) {
                    builder.code = code;
                }
            }
            String detail = Json.string(payload, "detail");
            if (detail != null && !detail.isEmpty() && !detail.equals(message)) {
                builder.details.putIfAbsent("detail", detail);
            }
        }

        if (message.isEmpty() && status >= 300 && status < 400) {
            String location = header(headers, "location");
            message = "the gateway answered " + status
                    + " and this client does not follow that redirect; Location was "
                    + (location.isEmpty() ? "(none)" : "\"" + location + "\"");
            if (builder.code == null || builder.code.isEmpty()) {
                builder.code = "UNEXPECTED_REDIRECT";
            }
        }
        if (message.isEmpty()) {
            String trimmed = rawBody == null ? "" : rawBody.trim();
            message = trimmed.isEmpty()
                    ? "HTTP " + status
                    : trimmed.substring(0, Math.min(500, trimmed.length()));
        }

        builder.message = message;
        builder.retryAfterSeconds = parseRetryAfter(header(headers, "retry-after"));
        return builder.build();
    }

    private static String header(Map<String, String> headers, String name) {
        if (headers == null) {
            return "";
        }
        String value = headers.get(name);
        if (value != null) {
            return value;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue() == null ? "" : entry.getValue();
            }
        }
        return "";
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
