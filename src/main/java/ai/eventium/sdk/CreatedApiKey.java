package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * {@code POST /api/api-keys} — the one response that carries a secret.
 *
 * <p>{@link #key()} is returned once and never again. Store it before the
 * value goes out of scope. {@link #toString()} masks it, so logging the
 * result of a create call does not write a live credential to disk.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record CreatedApiKey(
        Map<String, Object> raw,
        String key,
        String id,
        String name) {

    /** Build a CreatedApiKey from a decoded response object. */
    static CreatedApiKey from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new CreatedApiKey(
                source,
                firstNonNull(Json.string(source, "key"), Json.string(source, "api_key")),
                firstNonNull(Json.string(source, "id"), Json.string(source, "key_id")),
                Json.string(source, "name"));
    }

    /** key, when the response carried it. */
    public Optional<String> keyValue() {
        return Optional.ofNullable(key);
    }

    /** id, when the response carried it. */
    public Optional<String> idValue() {
        return Optional.ofNullable(id);
    }

    /** name, when the response carried it. */
    public Optional<String> nameValue() {
        return Optional.ofNullable(name);
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

    @Override
    public String toString() {
        return "CreatedApiKey{id=" + id + ", name=" + name
                + ", key=" + Redaction.mask(key) + '}';
    }

}
