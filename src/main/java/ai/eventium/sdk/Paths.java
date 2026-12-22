package ai.eventium.sdk;

import java.util.Map;

/**
 * Every path this SDK calls, named once.
 *
 * <p>{@code ContractCoverageTest} asserts each one is present in the pinned
 * OpenAPI document, so a typo or an operation that was never published cannot
 * reach a release — the same guard the Python and TypeScript SDKs carry, and
 * the three tables are compared against each other.
 */
final class Paths {

    static final String HEALTH = "/api/health";
    static final String HEALTH_DEPS = "/api/health/deps";
    static final String PUBLIC_CONFIG = "/api/public-config";
    static final String AUTH_SESSION = "/api/auth/session";
    static final String AUTH_LOGOUT = "/api/auth/logout";
    static final String ME_SCOPES = "/api/me/scopes";
    static final String ME_CAPABILITIES = "/api/me/capabilities";
    static final String API_KEYS = "/api/api-keys";
    static final String API_KEY_ITEM = "/api/api-keys/{key_id}";
    static final String CHAT_THREADS = "/api/chat/threads";
    static final String CHAT_STREAM = "/api/chat/stream";
    static final String WEBHOOK_EVENTS = "/api/webhooks/events";
    static final String WEBHOOK_ENDPOINTS = "/api/webhooks/endpoints";
    static final String WEBHOOK_ENDPOINT_ITEM = "/api/webhooks/endpoints/{endpoint_id}";
    static final String WEBHOOK_DELIVERIES = "/api/webhooks/deliveries";
    static final String WEBHOOK_TEST = "/api/webhooks/test";
    static final String MCP_TOOLS = "/api/mcp/tools";
    static final String MCP_TOOLS_INSTALL = "/api/mcp/tools/install";
    static final String MCP_TOOLS_INVOKE = "/api/mcp/tools/invoke";
    static final String SKILLS = "/api/skills";
    static final String SKILLS_INSTALL = "/api/skills/install";
    static final String MARKETPLACE_LISTINGS = "/api/marketplace/listings";
    static final String MARKETPLACE_INSTALL = "/api/marketplace/listings/{listing_id}/install";
    static final String DOCUMENTS_INGEST = "/api/documents/ingest";
    static final String MEDIA_UPLOADS_INIT = "/api/media/uploads/init";
    static final String WORKSPACE_AGENT_SELECTION =
            "/api/workspaces/{workspace_id}/agent-selection";
    static final String WORKSPACE_MEMORY_SELECTION =
            "/api/workspaces/{workspace_id}/memory-selection";

    // Added 2026-12-04. These three operations were live on the gateway and
    // absent from THIS table only -- the seven other SDKs with a path table
    // already carried them. Measured per table with a control path present
    // in all eight, because an earlier grep over whole language trees
    // reported java as covered: it was matching the vendored openapi.json
    // and test fixtures, not the table the coverage test reads.
    static final String DEV_AGENT_MODELS = "/api/dev/agent/models";
    static final String DEV_AGENT_TURN = "/api/dev/agent/turn";
    static final String DEVELOPER_MCP_TEST_CATALOG =
            "/api/developer/mcp-test/catalog";

    /**
     * The table, for the coverage test.
     *
     * <p>The keys are camelCase, which is this file's own convention and
     * NOT the other SDKs' -- python and kotlin both use snake_case
     * ({@code documents_ingest}). The previous comment claimed they
     * matched; corrected in place rather than left to mislead a future
     * cross-language key comparison. Nothing compares the keys today:
     * the coverage test compares PATHS, derived from the vendored
     * contract.
     */
    static final Map<String, String> ALL = Map.ofEntries(
            Map.entry("health", HEALTH),
            Map.entry("healthDeps", HEALTH_DEPS),
            Map.entry("publicConfig", PUBLIC_CONFIG),
            Map.entry("authSession", AUTH_SESSION),
            Map.entry("authLogout", AUTH_LOGOUT),
            Map.entry("meScopes", ME_SCOPES),
            Map.entry("meCapabilities", ME_CAPABILITIES),
            Map.entry("apiKeys", API_KEYS),
            Map.entry("apiKeyItem", API_KEY_ITEM),
            Map.entry("chatThreads", CHAT_THREADS),
            Map.entry("chatStream", CHAT_STREAM),
            Map.entry("webhookEvents", WEBHOOK_EVENTS),
            Map.entry("webhookEndpoints", WEBHOOK_ENDPOINTS),
            Map.entry("webhookEndpointItem", WEBHOOK_ENDPOINT_ITEM),
            Map.entry("webhookDeliveries", WEBHOOK_DELIVERIES),
            Map.entry("webhookTest", WEBHOOK_TEST),
            Map.entry("mcpTools", MCP_TOOLS),
            Map.entry("mcpToolsInstall", MCP_TOOLS_INSTALL),
            Map.entry("mcpToolsInvoke", MCP_TOOLS_INVOKE),
            Map.entry("skills", SKILLS),
            Map.entry("skillsInstall", SKILLS_INSTALL),
            Map.entry("marketplaceListings", MARKETPLACE_LISTINGS),
            Map.entry("marketplaceInstall", MARKETPLACE_INSTALL),
            Map.entry("documentsIngest", DOCUMENTS_INGEST),
            Map.entry("devAgentModels", DEV_AGENT_MODELS),
            Map.entry("devAgentTurn", DEV_AGENT_TURN),
            Map.entry("developerMcpTestCatalog", DEVELOPER_MCP_TEST_CATALOG),
            Map.entry("mediaUploadsInit", MEDIA_UPLOADS_INIT),
            Map.entry("workspaceAgentSelection", WORKSPACE_AGENT_SELECTION),
            Map.entry("workspaceMemorySelection", WORKSPACE_MEMORY_SELECTION));

    private Paths() {
    }

    /**
     * Fill a templated path, percent-encoding each value.
     *
     * <p>A raw identifier interpolated into a path lets {@code ../} or a
     * {@code ?} change which operation is called.
     */
    static String fill(String template, String name, String value) {
        return template.replace("{" + name + "}", Validate.pathSegment(value, name));
    }
}
