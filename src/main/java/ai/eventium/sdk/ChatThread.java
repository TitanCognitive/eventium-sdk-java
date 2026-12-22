package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * A normalised chat thread (ThreadV1).
 *
 * <p>Named ChatThread rather than Thread on purpose: a type called Thread in
 * this package would shadow {@link java.lang.Thread} for every file in it,
 * which silently breaks {@code Thread.sleep} in the request loop.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record ChatThread(
        Map<String, Object> raw,
        String id,
        String clientThreadId,
        String title,
        String mode,
        String workspaceId,
        String projectId,
        String channelId,
        String createdAt) {

    /** Build a ChatThread from a decoded response object. */
    static ChatThread from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(unwrap(raw));
        return new ChatThread(
                source,
                firstNonNull(Json.string(source, "id"), Json.string(source, "thread_id")),
                Json.string(source, "client_thread_id"),
                Json.string(source, "title"),
                Json.string(source, "mode"),
                Json.string(source, "workspace_id"),
                Json.string(source, "project_id"),
                Json.string(source, "channel_id"),
                Json.string(source, "created_at"));
    }

    /**
     * Unwrap the {@code thread} envelope the gateway actually returns.
     *
     * <p>Measured against production 2026-12-11: {@code POST /api/chat/threads}
     * answers {@code {"schema_version":"1.0","thread":{...,"id":"<uuid>"}}}.
     * Reading {@code id} from the OUTER object therefore yields null on every
     * successful create -- the call works, the thread exists, and the SDK hands
     * back an object with no id. Nothing failed, so nothing reported it.
     *
     * <p>Both shapes are accepted rather than only the nested one: several
     * fixtures return the thread flat, and a reader that handles one shape of a
     * response it did not construct is a reader waiting for the other shape.
     */
    private static Map<String, Object> unwrap(Map<String, Object> raw) {
        if (raw == null) {
            return Map.of();
        }
        Object nested = raw.get("thread");
        if (nested instanceof Map<?, ?> map) {
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                out.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return out;
        }
        return raw;
    }

    /** id, when the response carried it. */
    public Optional<String> idValue() {
        return Optional.ofNullable(id);
    }

    /** clientThreadId, when the response carried it. */
    public Optional<String> clientThreadIdValue() {
        return Optional.ofNullable(clientThreadId);
    }

    /** title, when the response carried it. */
    public Optional<String> titleValue() {
        return Optional.ofNullable(title);
    }

    /** mode, when the response carried it. */
    public Optional<String> modeValue() {
        return Optional.ofNullable(mode);
    }

    /** workspaceId, when the response carried it. */
    public Optional<String> workspaceIdValue() {
        return Optional.ofNullable(workspaceId);
    }

    /** projectId, when the response carried it. */
    public Optional<String> projectIdValue() {
        return Optional.ofNullable(projectId);
    }

    /** channelId, when the response carried it. */
    public Optional<String> channelIdValue() {
        return Optional.ofNullable(channelId);
    }

    /** createdAt, when the response carried it. */
    public Optional<String> createdAtValue() {
        return Optional.ofNullable(createdAt);
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

}
