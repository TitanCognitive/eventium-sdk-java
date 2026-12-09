package ai.eventium.sdk;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * One {@code eventium.chat.event.v1} record from a streamed chat response.
 *
 * <p>{@link #type()} is a plain string rather than an enum: a future gateway
 * release may add a type, and an enum would turn that into an exception in a
 * client that is otherwise working. {@link #TYPES} lists the ones the contract
 * defines today, for callers that want to check.
 *
 * <p>{@link #raw()} holds the whole decoded event, so a field this release
 * does not name stays reachable rather than being dropped.
 */
public record ChatEvent(Map<String, Object> raw) {

    /** The event types the contract defines. */
    public static final Set<String> TYPES = Set.of(
            "request.accepted",
            "atlas.evidence",
            "atlas.no_evidence",
            "atlas.write.acknowledged",
            "response.delta",
            "done",
            "error",
            "request.cancelled",
            "approval.required",
            "approval.decision_reserved",
            "approval.decision_recorded",
            "approval.approved",
            "approval.rejected",
            "approval.abandoned");

    /** Types that end a stream. {@code done} is the only success terminal. */
    public static final Set<String> TERMINAL =
            Set.of("done", "error", "request.cancelled");

    /** Build an event from a decoded NDJSON line. */
    static ChatEvent from(Map<String, Object> raw) {
        return new ChatEvent(Json.immutable(raw));
    }

    public Optional<String> schemaVersion() {
        return Optional.ofNullable(Json.string(raw, "schema_version"));
    }

    public Optional<String> eventId() {
        return Optional.ofNullable(Json.string(raw, "event_id"));
    }

    public Optional<String> requestId() {
        return Optional.ofNullable(Json.string(raw, "request_id"));
    }

    public Optional<Long> sequence() {
        return Optional.ofNullable(Json.integer(raw, "sequence"));
    }

    /** The event type, e.g. {@code response.delta}. */
    public Optional<String> type() {
        return Optional.ofNullable(Json.string(raw, "type"));
    }

    /** The event's {@code data} object, or an empty map. */
    public Map<String, Object> data() {
        return Json.object(raw, "data");
    }

    public Optional<String> occurredAt() {
        return Optional.ofNullable(Json.string(raw, "occurred_at"));
    }

    /** Whether this event ends the stream. */
    public boolean isTerminal() {
        return TERMINAL.contains(type().orElse(""));
    }

    /**
     * The incremental text of a {@code response.delta} event, else {@code ""}.
     *
     * <p>Returns an empty string rather than an {@link Optional} so that
     * concatenating a whole stream is a plain loop.
     */
    public String text() {
        if (!"response.delta".equals(type().orElse(""))) {
            return "";
        }
        Map<String, Object> data = data();
        for (String key : new String[] {"delta", "text", "content"}) {
            String value = Json.string(data, key);
            if (value != null) {
                return value;
            }
        }
        return "";
    }

    @Override
    public String toString() {
        return "ChatEvent{type=" + type().orElse("?")
                + ", sequence=" + sequence().map(String::valueOf).orElse("?")
                + ", eventId=" + eventId().orElse("?") + '}';
    }
}
