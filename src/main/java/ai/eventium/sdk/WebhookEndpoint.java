package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * A registered delivery destination.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record WebhookEndpoint(
        Map<String, Object> raw,
        String id,
        String url,
        Boolean active,
        String createdAt,
        List<String> events) {

    /** Build a WebhookEndpoint from a decoded response object. */
    static WebhookEndpoint from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new WebhookEndpoint(
                source,
                firstNonNull(Json.string(source, "id"), Json.string(source, "endpoint_id")),
                Json.string(source, "url"),
                Json.bool(source, "active"),
                Json.string(source, "created_at"),
                Json.strings(source, "events"));
    }

    /** id, when the response carried it. */
    public Optional<String> idValue() {
        return Optional.ofNullable(id);
    }

    /** url, when the response carried it. */
    public Optional<String> urlValue() {
        return Optional.ofNullable(url);
    }

    /** active, when the response carried it. */
    public Optional<Boolean> activeValue() {
        return Optional.ofNullable(active);
    }

    /** createdAt, when the response carried it. */
    public Optional<String> createdAtValue() {
        return Optional.ofNullable(createdAt);
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

}
