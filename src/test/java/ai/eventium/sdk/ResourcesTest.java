package ai.eventium.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.eventium.sdk.ApiStatusException.NotFoundException;
import ai.eventium.sdk.ApiStatusException.PermissionDeniedException;
import ai.eventium.sdk.ApiStatusException.ServiceUnavailableException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Request serialisation and response parsing, one test per operation.
 *
 * <p>Assertions are on the wire: the method, the path, the query and the exact
 * JSON body sent. A method that reads a response correctly but sends the wrong
 * body is the failure a round-trip test through a hand-written mock misses.
 *
 * <p>The bodies asserted here are deliberately identical to the ones the
 * Python and TypeScript suites assert, so the three SDKs cannot drift into
 * sending different requests for the same call.
 */
class ResourcesTest {

    private static final String WORKSPACE = "0b1d1b2a-0000-4000-8000-000000000001";
    private static final String PROJECT = "0b1d1b2a-0000-4000-8000-000000000002";
    private static final String THREAD_CLIENT_ID = "0b1d1b2a-0000-4000-8000-000000000003";

    // -- health and platform --------------------------------------------

    @Test
    @DisplayName("health check reads status and commit")
    void healthCheck() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.HEALTH, 200,
                    "{\"status\":\"ok\",\"commit_sha\":\"abc123\"}");
            try (Eventium client = gateway.anonymousClient()) {
                Health health = client.health().check();
                assertTrue(health.healthy());
                assertEquals("abc123", health.commitSha());
            }
            assertEquals("GET", gateway.last().method);
            assertEquals(Paths.HEALTH, gateway.last().path);
        }
    }

    @ParameterizedTest
    @CsvSource({
        "'{\"status\":\"ok\"}',true",
        "'{\"status\":\"healthy\"}',true",
        "'{\"ok\":true}',true",
        "'{\"status\":\"degraded\"}',false",
        "'{\"ok\":false}',false",
        "'{}',false",
    })
    @DisplayName("reads both health shapes and nothing else")
    void healthShapes(String body, boolean expected) throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.HEALTH, 200, body);
            try (Eventium client = gateway.anonymousClient()) {
                assertEquals(expected, client.health().check().healthy());
            }
        }
    }

    @Test
    @DisplayName("dependency health and public config are read as open objects")
    void dependenciesAndConfig() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.HEALTH_DEPS, 200,
                    "{\"supabase\":\"ok\",\"atlas\":\"degraded\"}");
            gateway.route("GET", Paths.PUBLIC_CONFIG, 200,
                    "{\"mcp_url\":\"https://mcp.eventium.ai/mcp\","
                            + "\"feature_flags\":{\"mcp_enabled\":true}}");
            try (Eventium client = gateway.anonymousClient()) {
                assertEquals("degraded", client.health().dependencies().get("atlas"));
                PublicConfig config = client.platform().config();
                assertEquals("https://mcp.eventium.ai/mcp", config.mcpUrl());
                // featureFlags() was removed before first publication (see
                // PublicConfig:45, 2026-12-04); the TS lane did the same in 7939a1e.
                // The ASSERTION BELOW IS KEPT ANYWAY, because it does not use the
                // removed accessor -- it reads raw(), which the removal note itself
                // says still carries feature_flags. So it pins the property that
                // survived the removal rather than the one that went away, and
                // dropping it would have silently retired a live guarantee.
                assertEquals(Map.of("mcp_enabled", Boolean.TRUE), config.raw().get("feature_flags"));
            }
        }
    }

    // -- identity -------------------------------------------------------

    @Test
    @DisplayName("scopes are read from any of the page keys the gateway uses")
    void scopes() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 200,
                    "{\"scopes\":[{\"id\":\"" + WORKSPACE + "\",\"kind\":\"workspace\","
                            + "\"name\":\"Orion Test\"},{\"id\":\"" + PROJECT
                            + "\",\"kind\":\"project\",\"name\":\"Helios\"}]}");
            try (Eventium client = gateway.client()) {
                List<Scope> scopes = client.me().scopes();
                assertEquals(2, scopes.size());
                assertEquals(List.of("workspace", "project"),
                        scopes.stream().map(Scope::kind).toList());
                assertEquals("Helios", scopes.get(1).name());
            }
        }

        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 200, "{\"items\":[{\"id\":\"s1\"}]}");
            try (Eventium client = gateway.client()) {
                assertEquals(1, client.me().scopes().size());
            }
        }
    }

    @Test
    @DisplayName("capabilities send the workspace only when given")
    void capabilities() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_CAPABILITIES, 200,
                    "{\"schema_version\":\"capability.v1\","
                            + "\"capabilities\":{\"apex_workspace\":true,"
                            + "\"chat\":{\"granted\":false},\"forge\":{\"granted\":true}}}");
            try (Eventium client = gateway.client()) {
                CapabilityDocument document = client.me().capabilities();
                assertTrue(gateway.last().query.isEmpty());
                assertTrue(document.allows("apex_workspace"));
                assertFalse(document.allows("runtime_admin"));
                // The object form, which the contract also uses.
                assertFalse(document.allows("chat"));
                assertTrue(document.allows("forge"));

                client.me().capabilities(WORKSPACE);
                assertEquals(WORKSPACE, gateway.last().query.get("workspace_id"));
            }
        }
    }

    @Test
    @DisplayName("an unowned scope surfaces as 404, not as an empty document")
    void unownedScope() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_CAPABILITIES, 404, "{\"error\":\"unknown scope\"}");
            try (Eventium client = gateway.client()) {
                assertThrows(NotFoundException.class, () -> client.me().capabilities(WORKSPACE));
            }
        }
    }

    @Test
    @DisplayName("a 503 from the entitlement authority is not an empty capability set")
    void entitlementAuthorityFailsClosed() throws IOException {
        // It fails closed, and "unknown" is not "denied" - a client that
        // defaulted to an empty set would show a user the wrong answer.
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_CAPABILITIES, 503, "{\"error\":\"down\"}");
            try (Eventium client = gateway.client()) {
                assertThrows(ServiceUnavailableException.class,
                        () -> client.me().capabilities(WORKSPACE));
            }
        }
    }

    // -- api keys -------------------------------------------------------

    // SDK-DEFECT-01. The contract declares this response as {"keys": [...]},
    // and this fixture previously said {"items": [...]} -- a shape the
    // operation does not return. The test passed, the SDK returned an empty
    // list against the real gateway, and the fixture was the thing hiding it.
    // Fixtures for a documented response now use the documented key.
    @Test
    @DisplayName("api keys list carries metadata and no secret")
    void apiKeysList() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.API_KEYS, 200,
                    "{\"keys\":[{\"id\":\"k1\",\"name\":\"ci\",\"active\":true,"
                            + "\"scopes\":[\"chat:read\"]},"
                            + "{\"id\":\"k2\",\"name\":\"prod\",\"active\":false,"
                            + "\"scopes\":[]}]}");
            try (Eventium client = gateway.client()) {
                List<ApiKey> keys = client.apiKeys().list();
                // The size is the assertion that fails on the defect: the old
                // code read no collection at all and returned an empty list,
                // not a wrong one.
                assertEquals(2, keys.size());
                assertEquals(List.of("k1", "k2"),
                        keys.stream().map(ApiKey::id).toList());
                assertEquals("ci", keys.get(0).name());
                assertEquals(List.of("chat:read"), keys.get(0).scopes());
                assertFalse(keys.get(0).raw().containsKey("key"));
            }
        }
    }

    @Test
    @DisplayName("api keys list still accepts the generic collection key")
    void apiKeysListGenericKey() throws IOException {
        // Appending "keys" must not cost us tolerance of a gateway that
        // answers with the generic shape instead.
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.API_KEYS, 200,
                    "{\"items\":[{\"id\":\"k1\",\"name\":\"ci\"}]}");
            try (Eventium client = gateway.client()) {
                assertEquals(List.of("k1"),
                        client.apiKeys().list().stream().map(ApiKey::id).toList());
            }
        }
    }

    @Test
    @DisplayName("no api keys is an empty list, not a failure")
    void apiKeysListEmpty() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.API_KEYS, 200, "{\"keys\":[]}");
            try (Eventium client = gateway.client()) {
                assertEquals(List.of(), client.apiKeys().list());
            }
        }
    }

    @Test
    @DisplayName("api key create sends the documented body and masks the secret")
    void apiKeyCreate() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.API_KEYS, 200,
                    "{\"id\":\"k2\",\"name\":\"ci\",\"key\":\"evk_new_secret\"}");
            try (Eventium client = gateway.client()) {
                CreatedApiKey created =
                        client.apiKeys().create("ci", List.of("chat:read", "chat:write"));
                assertEquals(Map.of("name", "ci",
                                "scopes", List.of("chat:read", "chat:write")),
                        gateway.last().body());
                assertEquals("evk_new_secret", created.key());
                // Logging the result must not write a live credential to disk.
                assertFalse(created.toString().contains("evk_new_secret"));
            }
        }
    }

    @Test
    @DisplayName("api key create omits scopes when none are given, and validates")
    void apiKeyCreateValidation() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.API_KEYS, 200, "{\"key\":\"evk_new\"}");
            try (Eventium client = gateway.client()) {
                client.apiKeys().create("ci", null);
                assertEquals(Map.of("name", "ci"), gateway.last().body());
                assertThrows(IllegalArgumentException.class,
                        () -> client.apiKeys().create("  ", null));
            }
        }
    }

    @Test
    @DisplayName("api key delete addresses the right resource and encodes the id")
    void apiKeyDelete() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("DELETE", "/api/api-keys/k1", 200, "{\"deleted\":true}",
                    Paths.API_KEY_ITEM);
            try (Eventium client = gateway.client()) {
                client.apiKeys().delete("k1");
                assertEquals("/api/api-keys/k1", gateway.last().path);
                assertThrows(IllegalArgumentException.class, () -> client.apiKeys().delete(""));
            }
        }
    }

    // -- webhooks -------------------------------------------------------

    @Test
    @DisplayName("the event catalogue is read whether it holds objects or strings")
    void eventCatalogue() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.WEBHOOK_EVENTS, 200,
                    "{\"events\":[{\"type\":\"chat.completed\",\"description\":\"done\"}]}");
            try (Eventium client = gateway.client()) {
                assertEquals("chat.completed", client.webhooks().eventTypes().get(0).type());
            }
        }
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.WEBHOOK_EVENTS, 200,
                    "{\"events\":[\"chat.completed\"]}");
            try (Eventium client = gateway.client()) {
                assertEquals("chat.completed", client.webhooks().eventTypes().get(0).type());
            }
        }
    }

    @Test
    @DisplayName("endpoint create sends the documented body")
    void endpointCreate() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.WEBHOOK_ENDPOINTS, 200, "{\"id\":\"e1\"}");
            try (Eventium client = gateway.client()) {
                client.webhooks().endpoints().create(
                        "https://r.example.com/h", List.of("chat.completed"), "prod");
                assertEquals(Map.of(
                                "url", "https://r.example.com/h",
                                "events", List.of("chat.completed"),
                                "description", "prod"),
                        gateway.last().body());
            }
        }
    }

    @Test
    @DisplayName("endpoint create refuses an empty event list and a plaintext destination")
    void endpointCreateValidation() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            try (Eventium client = gateway.client()) {
                assertThrows(IllegalArgumentException.class,
                        () -> client.webhooks().endpoints().create(
                                "https://r.example.com/h", List.of(), null));
                // A delivery carries tenant data and a signature.
                IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                        () -> client.webhooks().endpoints().create(
                                "http://receiver.example.com/h", List.of("x"), null));
                assertTrue(error.getMessage().contains("plaintext"));
                assertThrows(IllegalArgumentException.class,
                        () -> client.webhooks().endpoints().create("ftp://x/y", List.of("x"), null));
            }
            assertEquals(0, gateway.totalRequests());
        }
    }

    @Test
    @DisplayName("a localhost plaintext destination is allowed for development")
    void localhostDestinationAllowed() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.WEBHOOK_ENDPOINTS, 200, "{\"id\":\"e1\"}");
            try (Eventium client = gateway.client()) {
                client.webhooks().endpoints().create(
                        "http://localhost:9000/hook", List.of("webhook.test"), null);
                assertEquals("http://localhost:9000/hook", gateway.last().body().get("url"));
            }
        }
    }

    @Test
    @DisplayName("endpoint update refuses an empty patch")
    void endpointUpdate() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("PATCH", "/api/webhooks/endpoints/e1", 200,
                    "{\"id\":\"e1\",\"active\":false}", Paths.WEBHOOK_ENDPOINT_ITEM);
            try (Eventium client = gateway.client()) {
                client.webhooks().endpoints().update("e1", null, null, false);
                assertEquals("PATCH", gateway.last().method);
                assertEquals(Map.of("active", false), gateway.last().body());
                assertThrows(IllegalArgumentException.class,
                        () -> client.webhooks().endpoints().update("e1", null, null, null));
            }
        }
    }

    @Test
    @DisplayName("endpoint delete is soft by default and hard on request")
    void endpointDelete() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("DELETE", "/api/webhooks/endpoints/e1", 200, "{\"deleted\":true}",
                    Paths.WEBHOOK_ENDPOINT_ITEM);
            try (Eventium client = gateway.client()) {
                client.webhooks().endpoints().delete("e1");
                assertTrue(gateway.last().query.isEmpty());
                client.webhooks().endpoints().delete("e1", true);
                assertEquals("true", gateway.last().query.get("hard"));
            }
        }
    }

    @Test
    @DisplayName("deliveries send a limit only when given, and validate it")
    void deliveries() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.WEBHOOK_DELIVERIES, 200,
                    "{\"deliveries\":[{\"id\":\"d1\",\"status\":\"delivered\","
                            + "\"response_status\":200}]}");
            try (Eventium client = gateway.client()) {
                List<WebhookDelivery> deliveries = client.webhooks().deliveries(5);
                assertEquals("5", gateway.last().query.get("limit"));
                assertEquals(200L, deliveries.get(0).responseStatus());
                client.webhooks().deliveries();
                assertTrue(gateway.last().query.isEmpty());
                assertThrows(IllegalArgumentException.class,
                        () -> client.webhooks().deliveries(0));
            }
        }
    }

    @Test
    @DisplayName("the test emitter defaults to the documented event type")
    void sendTest() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.WEBHOOK_TEST, 200, "{\"queued\":true}");
            try (Eventium client = gateway.client()) {
                WebhookTestResult result =
                        client.webhooks().sendTest(null, Map.of("hello", "world"), null);
                assertEquals(Map.of("event_type", "webhook.test",
                                "data", Map.of("hello", "world")),
                        gateway.last().body());
                assertEquals(Boolean.TRUE, result.queued());
            }
        }
    }

    // -- chat -----------------------------------------------------------

    @Test
    @DisplayName("thread create pins the schema version and mints a client id")
    void threadCreate() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.CHAT_THREADS, 201, "{\"id\":\"t1\"}");
            try (Eventium client = gateway.client()) {
                client.chat().threads().create("single", THREAD_CLIENT_ID, "Hello");
                assertEquals(Map.of(
                                "schema_version", "1.0",
                                "client_thread_id", THREAD_CLIENT_ID,
                                "mode", "single",
                                "title", "Hello"),
                        gateway.last().body());

                client.chat().threads().create(null, null, null);
                String minted = String.valueOf(gateway.last().body().get("client_thread_id"));
                assertEquals(36, minted.length());
                assertEquals("single", gateway.last().body().get("mode"));
            }
        }
    }

    @Test
    @DisplayName("thread create scopes to a project and validates its arguments")
    void threadCreateScoped() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.CHAT_THREADS, 201, "{\"id\":\"t1\"}");
            try (Eventium client = gateway.client()) {
                client.chat().threads().create(
                        "multi", THREAD_CLIENT_ID, null, WORKSPACE, PROJECT, null);
                assertEquals("multi", gateway.last().body().get("mode"));
                assertEquals(WORKSPACE, gateway.last().body().get("workspace_id"));
                assertEquals(PROJECT, gateway.last().body().get("project_id"));

                assertThrows(IllegalArgumentException.class,
                        () -> client.chat().threads().create("duplex", THREAD_CLIENT_ID, null));
                assertThrows(IllegalArgumentException.class,
                        () -> client.chat().threads().create("single", "thread-1", null));
            }
        }
    }

    @Test
    @DisplayName("re-sending the same client thread id sends an identical body")
    void threadCreateIsIdempotentByDesign() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.CHAT_THREADS, 201, "{\"id\":\"t1\"}");
            try (Eventium client = gateway.client()) {
                client.chat().threads().create("single", THREAD_CLIENT_ID, "x");
                Map<String, Object> first = gateway.last().body();
                client.chat().threads().create("single", THREAD_CLIENT_ID, "x");
                assertEquals(first, gateway.last().body());
            }
        }
    }

    @Test
    @DisplayName("threads list reads the threads key")
    void threadsList() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.CHAT_THREADS, 200,
                    "{\"threads\":[{\"id\":\"t1\",\"title\":\"First\",\"mode\":\"single\"}]}");
            try (Eventium client = gateway.client()) {
                assertEquals("First", client.chat().threads().list().get(0).title());
            }
        }
    }

    // -- mcp, skills, marketplace ---------------------------------------

    @Test
    @DisplayName("mcp tools list, install and invoke")
    void mcpTools() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.MCP_TOOLS, 200,
                    "{\"tools\":[{\"name\":\"atlas.recall\",\"installed\":true}]}");
            gateway.route("POST", Paths.MCP_TOOLS_INSTALL, 200, "{\"installed\":true}");
            gateway.route("POST", Paths.MCP_TOOLS_INVOKE, 200, "{\"result\":{\"ok\":true}}");
            try (Eventium client = gateway.client()) {
                assertEquals("atlas.recall", client.mcp().tools().list().get(0).name());

                client.mcp().tools().install("atlas.recall", "workspace");
                assertEquals(Map.of("tool", "atlas.recall", "scope", "workspace"),
                        gateway.last().body());

                Map<String, Object> result =
                        client.mcp().tools().invoke("atlas.recall", Map.of("q", "helios"));
                assertEquals(Map.of("tool", "atlas.recall", "arguments", Map.of("q", "helios")),
                        gateway.last().body());
                assertEquals(Map.of("ok", true), result.get("result"));

                assertThrows(IllegalArgumentException.class,
                        () -> client.mcp().tools().invoke("", null));
            }
        }
    }

    @Test
    @DisplayName("skills list returns the open object unchanged")
    void skills() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.SKILLS, 200, "{\"skills\":[],\"meta\":{\"count\":0}}");
            gateway.route("POST", Paths.SKILLS_INSTALL, 200, "{\"installed\":true}");
            try (Eventium client = gateway.client()) {
                assertEquals(List.of(), client.skills().list().get("skills"));
                client.skills().install("summarise", "project");
                assertEquals(Map.of("skill", "summarise", "scope", "project"),
                        gateway.last().body());
            }
        }
    }

    @Test
    @DisplayName("marketplace list, create and install")
    void marketplace() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.MARKETPLACE_LISTINGS, 200,
                    "{\"listings\":[{\"id\":\"l1\",\"name\":\"Researcher\","
                            + "\"version\":\"1.2.0\"}]}");
            gateway.route("POST", Paths.MARKETPLACE_LISTINGS, 201, "{\"id\":\"l1\"}");
            gateway.route("POST", "/api/marketplace/listings/l1/install", 200,
                    "{\"installed\":true}", Paths.MARKETPLACE_INSTALL);
            try (Eventium client = gateway.client()) {
                assertEquals("1.2.0", client.marketplace().listListings().get(0).version());

                client.marketplace().createListing(Map.of("name", "Researcher"));
                assertEquals(Map.of("name", "Researcher"), gateway.last().body());
                assertThrows(IllegalArgumentException.class,
                        () -> client.marketplace().createListing(Map.of()));

                client.marketplace().install("l1", Map.of("scope", "workspace"));
                assertEquals("/api/marketplace/listings/l1/install", gateway.last().path);
                assertEquals(Map.of("scope", "workspace"), gateway.last().body());
            }
        }
    }

    @Test
    @DisplayName("the commercial gate surfaces as a permission error with its code")
    void commercialGate() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", "/api/marketplace/listings/l1/install", 403,
                    MockGateway.canonicalError(
                            "SUBSCRIPTION_REQUIRED", "a subscription is required", false),
                    Paths.MARKETPLACE_INSTALL);
            try (Eventium client = gateway.client()) {
                PermissionDeniedException error = assertThrows(PermissionDeniedException.class,
                        () -> client.marketplace().install("l1", null));
                assertEquals("SUBSCRIPTION_REQUIRED", error.code());
            }
        }
    }

    // -- documents, media, workspaces -----------------------------------

    @Test
    @DisplayName("documents ingest requires exactly one source")
    void documentsIngest() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.DOCUMENTS_INGEST, 202,
                    "{\"job_id\":\"j1\",\"status\":\"queued\"}");
            try (Eventium client = gateway.client()) {
                DocumentIngestReceipt receipt = client.documents()
                        .ingest("Helios launches in March", null, "Helios", null, null);
                assertEquals(Map.of("content", "Helios launches in March", "title", "Helios"),
                        gateway.last().body());
                assertEquals("j1", receipt.jobId());

                client.documents().ingest(null, "https://example.com/a.pdf", null, null, PROJECT);
                assertEquals(Map.of("url", "https://example.com/a.pdf", "project_id", PROJECT),
                        gateway.last().body());

                assertThrows(IllegalArgumentException.class,
                        () -> client.documents().ingest(null, null, null, null, null));
                assertThrows(IllegalArgumentException.class,
                        () -> client.documents().ingest("a", "https://x", null, null, null));
            }
        }
    }

    @Test
    @DisplayName("media init forwards the descriptor and sends an idempotency key when given")
    void mediaInit() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.MEDIA_UPLOADS_INIT, 200, "{\"upload_id\":\"u1\"}");
            try (Eventium client = gateway.client()) {
                Map<String, Object> result = client.media()
                        .initUpload(Map.of("filename", "a.png", "content_type", "image/png"));
                assertEquals("u1", result.get("upload_id"));
                assertEquals("a.png", gateway.last().body().get("filename"));
                // INVERTED 2026-12-11. This asserted the header was ABSENT when
                // the caller passed none -- it encoded the defect as the
                // expectation, so it would have failed the fix and passed the
                // bug. The gateway requires Idempotency-Key on every mutating
                // operation (422 VALIDATION_FAILED, details.field), so the
                // transport mints one. Assert it is a real value, not just
                // non-null: an empty string is also "not null".
                String mintedKey = gateway.last().header("Idempotency-Key");
                assertNotNull(mintedKey, "no Idempotency-Key was sent on a POST");
                assertFalse(mintedKey.isEmpty(), "the minted key was empty");

                client.media().initUpload(Map.of("filename", "a.png"), "abc-123");
                assertEquals("abc-123", gateway.last().header("Idempotency-Key"));

                assertThrows(IllegalArgumentException.class,
                        () -> client.media().initUpload(Map.of()));
            }
        }
    }

    @Test
    @DisplayName("workspace selections address the right path and refuse an empty body")
    void workspaceSelections() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", "/api/workspaces/" + WORKSPACE + "/agent-selection", 200,
                    "{\"selected\":true}", Paths.WORKSPACE_AGENT_SELECTION);
            gateway.route("POST", "/api/workspaces/" + WORKSPACE + "/memory-selection", 200,
                    "{\"selected\":true}", Paths.WORKSPACE_MEMORY_SELECTION);
            try (Eventium client = gateway.client()) {
                client.workspaces().selectAgent(WORKSPACE, Map.of("agent_id", "a1"));
                assertEquals("/api/workspaces/" + WORKSPACE + "/agent-selection",
                        gateway.last().path);
                assertEquals(Map.of("agent_id", "a1"), gateway.last().body());

                client.workspaces().selectMemory(WORKSPACE, Map.of("bank_id", "b1"));
                assertEquals(Map.of("bank_id", "b1"), gateway.last().body());

                assertThrows(IllegalArgumentException.class,
                        () -> client.workspaces().selectAgent(WORKSPACE, Map.of()));
            }
        }
    }

    // -- forward compatibility and encoding -----------------------------

    @Test
    @DisplayName("unknown response fields stay reachable")
    void unknownFieldsPreserved() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.CHAT_THREADS, 200,
                    "{\"threads\":[{\"id\":\"t1\",\"a_future_field\":{\"nested\":1}}]}");
            try (Eventium client = gateway.client()) {
                ChatThread thread = client.chat().threads().list().get(0);
                assertEquals(Map.of("nested", 1L), thread.raw().get("a_future_field"));
            }
        }
    }

    @Test
    @DisplayName("an unrecognised page shape yields an empty list rather than throwing")
    void unrecognisedPageShape() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.CHAT_THREADS, 200, "{\"meta\":{\"total\":0}}");
            try (Eventium client = gateway.client()) {
                assertEquals(List.of(), client.chat().threads().list());
            }
        }
    }

    @Test
    @DisplayName("a path identifier cannot escape its operation")
    void pathTraversalEncoded() {
        // A raw identifier interpolated into a path lets ../ or a ? change
        // which operation is called.
        assertEquals("/api/api-keys/..%2F..%2Fadmin",
                Paths.fill(Paths.API_KEY_ITEM, "key_id", "../../admin"));
        assertEquals("/api/api-keys/k1%3Fhard%3Dtrue",
                Paths.fill(Paths.API_KEY_ITEM, "key_id", "k1?hard=true"));
        // A space must not become '+', which is what form encoding would do.
        assertEquals("/api/api-keys/a%20b", Paths.fill(Paths.API_KEY_ITEM, "key_id", "a b"));
    }
}
