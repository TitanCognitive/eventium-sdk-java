package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * One delivery attempt record.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record WebhookDelivery(
        Map<String, Object> raw,
        String id,
        String endpointId,
        String eventType,
        String status,
        Long responseStatus,
        String createdAt) {

    /** Build a WebhookDelivery from a decoded response object. */
    static WebhookDelivery from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new WebhookDelivery(
                source,
                firstNonNull(Json.string(source, "id"), Json.string(source, "delivery_id")),
                Json.string(source, "endpoint_id"),
                firstNonNull(Json.string(source, "event_type"), Json.string(source, "type")),
                Json.string(source, "status"),
                Json.integer(source, "response_status"),
                Json.string(source, "created_at"));
    }

    /** id, when the response carried it. */
    public Optional<String> idValue() {
        return Optional.ofNullable(id);
    }

    /** endpointId, when the response carried it. */
    public Optional<String> endpointIdValue() {
        return Optional.ofNullable(endpointId);
    }

    /** eventType, when the response carried it. */
    public Optional<String> eventTypeValue() {
        return Optional.ofNullable(eventType);
    }

    /** status, when the response carried it. */
    public Optional<String> statusValue() {
        return Optional.ofNullable(status);
    }

    /** responseStatus, when the response carried it. */
    public Optional<Long> responseStatusValue() {
        return Optional.ofNullable(responseStatus);
    }

    /** createdAt, when the response carried it. */
    public Optional<String> createdAtValue() {
        return Optional.ofNullable(createdAt);
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

}
