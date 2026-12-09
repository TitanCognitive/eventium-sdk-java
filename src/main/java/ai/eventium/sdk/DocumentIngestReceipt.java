package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * {@code POST /api/documents/ingest} — 202, the work was queued.
 *
 * <p>Queued is not ingested: poll the surface that owns the result rather
 * than assuming the document is retrievable when this returns.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record DocumentIngestReceipt(
        Map<String, Object> raw,
        String jobId,
        String status) {

    /** Build a DocumentIngestReceipt from a decoded response object. */
    static DocumentIngestReceipt from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new DocumentIngestReceipt(
                source,
                firstNonNull(Json.string(source, "job_id"), Json.string(source, "id")),
                Json.string(source, "status"));
    }

    /** jobId, when the response carried it. */
    public Optional<String> jobIdValue() {
        return Optional.ofNullable(jobId);
    }

    /** status, when the response carried it. */
    public Optional<String> statusValue() {
        return Optional.ofNullable(status);
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

}
