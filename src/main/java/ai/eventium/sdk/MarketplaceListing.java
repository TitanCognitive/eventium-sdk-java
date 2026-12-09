package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * One MarketplaceListingV1.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record MarketplaceListing(
        Map<String, Object> raw,
        String id,
        String name,
        String version) {

    /** Build a MarketplaceListing from a decoded response object. */
    static MarketplaceListing from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new MarketplaceListing(
                source,
                firstNonNull(Json.string(source, "id"), Json.string(source, "listing_id")),
                firstNonNull(Json.string(source, "name"), Json.string(source, "title")),
                Json.string(source, "version"));
    }

    /** id, when the response carried it. */
    public Optional<String> idValue() {
        return Optional.ofNullable(id);
    }

    /** name, when the response carried it. */
    public Optional<String> nameValue() {
        return Optional.ofNullable(name);
    }

    /** version, when the response carried it. */
    public Optional<String> versionValue() {
        return Optional.ofNullable(version);
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

}
