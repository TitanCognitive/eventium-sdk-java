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
        Map<String, Object> source = Json.immutable(raw);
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
