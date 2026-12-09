package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * API key metadata. The secret is never present here.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record ApiKey(
        Map<String, Object> raw,
        String id,
        String name,
        Boolean active,
        String createdAt,
        String lastUsedAt,
        List<String> scopes) {

    /** Build a ApiKey from a decoded response object. */
    static ApiKey from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new ApiKey(
                source,
                firstNonNull(Json.string(source, "id"), Json.string(source, "key_id")),
                Json.string(source, "name"),
                Json.bool(source, "active"),
                Json.string(source, "created_at"),
                Json.string(source, "last_used_at"),
                Json.strings(source, "scopes"));
    }

    /** id, when the response carried it. */
    public Optional<String> idValue() {
        return Optional.ofNullable(id);
    }

    /** name, when the response carried it. */
    public Optional<String> nameValue() {
        return Optional.ofNullable(name);
    }

    /** active, when the response carried it. */
    public Optional<Boolean> activeValue() {
        return Optional.ofNullable(active);
    }

    /** createdAt, when the response carried it. */
    public Optional<String> createdAtValue() {
        return Optional.ofNullable(createdAt);
    }

    /** lastUsedAt, when the response carried it. */
    public Optional<String> lastUsedAtValue() {
        return Optional.ofNullable(lastUsedAt);
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

}
