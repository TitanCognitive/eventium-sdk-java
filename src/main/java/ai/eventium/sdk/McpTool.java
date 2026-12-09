package ai.eventium.sdk;

import java.util.List;
import java.util.Map;
import java.util.Optional;


/**
 * One hosted MCP tool as the REST gateway lists it.
 *
 * <p>This is the gateway catalogue view. It is not an MCP protocol session;
 * see the SDK documentation for connecting an MCP client.
 *
 * <p>{@link #raw()} holds the whole decoded response, so a field this
 * release does not name stays reachable rather than being dropped.
 */
public record McpTool(
        Map<String, Object> raw,
        String name,
        String description,
        Boolean installed) {

    /** Build a McpTool from a decoded response object. */
    static McpTool from(Map<String, Object> raw) {
        Map<String, Object> source = Json.immutable(raw);
        return new McpTool(
                source,
                firstNonNull(Json.string(source, "name"), Json.string(source, "tool")),
                Json.string(source, "description"),
                Json.bool(source, "installed"));
    }

    /** name, when the response carried it. */
    public Optional<String> nameValue() {
        return Optional.ofNullable(name);
    }

    /** description, when the response carried it. */
    public Optional<String> descriptionValue() {
        return Optional.ofNullable(description);
    }

    /** installed, when the response carried it. */
    public Optional<Boolean> installedValue() {
        return Optional.ofNullable(installed);
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

}
