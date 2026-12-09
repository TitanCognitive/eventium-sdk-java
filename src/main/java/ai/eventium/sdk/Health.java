package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * {@code GET /api/health} — gateway liveness and the deployed commit.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record Health(
        Map<String, Object> raw,
        String status,
        String commitSha) {

    /** Build a Health from a decoded response object. */
    static Health from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new Health(
                source,
                Json.string(source, "status"),
                Json.string(source, "commit_sha"));
    }

    /** status, when the response carried it. */
    public Optional<String> statusValue() {
        return Optional.ofNullable(status);
    }

    /** commitSha, when the response carried it. */
    public Optional<String> commitShaValue() {
        return Optional.ofNullable(commitSha);
    }

    /**
     * Whether the gateway reported healthy.
     *
     * <p>{@code /api/health} has answered both {@code {"status":"ok"}} and a
     * boolean {@code {"ok":true}} across releases, so both are accepted;
     * anything else reads as not healthy rather than being guessed at.
     */
    public boolean healthy() {
        Object ok = raw.get("ok");
        if (ok instanceof Boolean) {
            return (Boolean) ok;
        }
        Object value = raw.get("status");
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        String text = value == null ? "" : String.valueOf(value).toLowerCase(java.util.Locale.ROOT);
        return text.equals("ok") || text.equals("healthy") || text.equals("pass")
                || text.equals("up");
    }

}
