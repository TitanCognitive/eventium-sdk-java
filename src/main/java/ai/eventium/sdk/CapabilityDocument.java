package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * {@code GET /api/me/capabilities} — one CapabilityDocumentV1.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record CapabilityDocument(
        Map<String, Object> raw,
        String schemaVersion) {

    /** Build a CapabilityDocument from a decoded response object. */
    static CapabilityDocument from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new CapabilityDocument(
                source,
                Json.string(source, "schema_version"));
    }

    /** schemaVersion, when the response carried it. */
    public Optional<String> schemaVersionValue() {
        return Optional.ofNullable(schemaVersion);
    }

    /** The capability object, or an empty map. */
    public Map<String, Object> capabilities() {
        return Json.object(raw, "capabilities");
    }

    /**
     * Whether {@code capability} is present and truthy.
     *
     * <p>A capability the document does not mention reads as not granted. The
     * server enforces entitlement regardless; this is for branching in a
     * client, never for making an access decision of your own.
     */
    public boolean allows(String capability) {
        Object value = capabilities().get(capability);
        if (value instanceof Map) {
            Map<?, ?> nested = (Map<?, ?>) value;
            Object granted = nested.get("granted");
            if (granted == null) {
                granted = nested.get("active");
            }
            // An object with neither flag is present and therefore granted;
            // absence of the key is what means "not granted".
            return granted == null || Boolean.TRUE.equals(granted);
        }
        return Boolean.TRUE.equals(value);
    }

}
