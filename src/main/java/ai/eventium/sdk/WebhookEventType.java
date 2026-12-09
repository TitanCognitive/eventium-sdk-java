package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * One entry from the webhook event catalogue.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record WebhookEventType(
        Map<String, Object> raw,
        String type,
        String description) {

    /** Build a WebhookEventType from a decoded response object. */
    static WebhookEventType from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new WebhookEventType(
                source,
                firstNonNull(Json.string(source, "type"), firstNonNull(Json.string(source, "event_type"), Json.string(source, "name"))),
                Json.string(source, "description"));
    }

    /** type, when the response carried it. */
    public Optional<String> typeValue() {
        return Optional.ofNullable(type);
    }

    /** description, when the response carried it. */
    public Optional<String> descriptionValue() {
        return Optional.ofNullable(description);
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

}
