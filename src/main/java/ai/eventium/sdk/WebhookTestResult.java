package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * {@code POST /api/webhooks/test} — the test event was queued.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record WebhookTestResult(
        Map<String, Object> raw,
        Boolean queued,
        String eventType) {

    /** Build a WebhookTestResult from a decoded response object. */
    static WebhookTestResult from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new WebhookTestResult(
                source,
                firstNonNull(Json.bool(source, "queued"), Json.bool(source, "ok")),
                firstNonNull(Json.string(source, "event_type"), Json.string(source, "type")));
    }

    /** queued, when the response carried it. */
    public Optional<Boolean> queuedValue() {
        return Optional.ofNullable(queued);
    }

    /** eventType, when the response carried it. */
    public Optional<String> eventTypeValue() {
        return Optional.ofNullable(eventType);
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

    private static Boolean firstNonNull(Boolean first, Boolean second) {
        return first != null ? first : second;
    }

}
