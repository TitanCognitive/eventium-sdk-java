package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * {@code GET /api/public-config} — unauthenticated service metadata.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record PublicConfig(
        Map<String, Object> raw,
        String mcpUrl,
        String mcpHubUrl,
        String apexPublicUrl) {

    /** Build a PublicConfig from a decoded response object. */
    static PublicConfig from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new PublicConfig(
                source,
                Json.string(source, "mcp_url"),
                Json.string(source, "mcp_hub_url"),
                Json.string(source, "apex_public_url"));
    }

    /** mcpUrl, when the response carried it. */
    public Optional<String> mcpUrlValue() {
        return Optional.ofNullable(mcpUrl);
    }

    /** mcpHubUrl, when the response carried it. */
    public Optional<String> mcpHubUrlValue() {
        return Optional.ofNullable(mcpHubUrl);
    }

    /** apexPublicUrl, when the response carried it. */
    public Optional<String> apexPublicUrlValue() {
        return Optional.ofNullable(apexPublicUrl);
    }

    // featureFlags() removed before first publication, 2026-12-04, as a
    // release decision. It was a DERIVED accessor over `raw` -- never a record
    // component -- so nothing is stored differently and nothing is lost:
    // raw() still holds the whole decoded response.
    //
    // Why: eight of the nine flags the server advertises appear in no
    // conditional on the deployed pin. A published accessor would make every
    // key a contract we could not remove without a breaking change. Adding to
    // a published SDK is easy; removing is breaking. Expose individual flags,
    // typed, once they enforce something.

}
