package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * One entry from {@code GET /api/me/scopes}.
 *
 * <p>A scope here is an addressable context the credential may act in — a
 * workspace, a project or a channel — not an OAuth permission string.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record Scope(
        Map<String, Object> raw,
        String id,
        String kind,
        String name) {

    /** Build a Scope from a decoded response object. */
    static Scope from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new Scope(
                source,
                firstNonNull(Json.string(source, "id"), firstNonNull(Json.string(source, "scope_id"), Json.string(source, "workspace_id"))),
                firstNonNull(Json.string(source, "kind"), firstNonNull(Json.string(source, "scope_kind"), Json.string(source, "type"))),
                firstNonNull(Json.string(source, "name"), Json.string(source, "title")));
    }

    /** id, when the response carried it. */
    public Optional<String> idValue() {
        return Optional.ofNullable(id);
    }

    /** kind, when the response carried it. */
    public Optional<String> kindValue() {
        return Optional.ofNullable(kind);
    }

    /** name, when the response carried it. */
    public Optional<String> nameValue() {
        return Optional.ofNullable(name);
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

}
