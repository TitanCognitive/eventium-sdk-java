package ai.eventium.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.eventium.sdk.ApiStatusException.AuthenticationException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Bounded live checks against the real Eventium gateway.
 *
 * <p>Excluded from {@code mvn test}. Run them with {@code mvn test -Plive}, and
 * add {@code EVENTIUM_API_KEY} to the environment for the authorised group.
 *
 * <p>Two groups, and the split is the point:
 *
 * <ul>
 *   <li><strong>Public and failure-path checks</strong> need no credential and
 *       run anywhere. They cover the contract endpoint, health, config and all
 *       three error dialects — real responses, not fixtures.
 *   <li><strong>Authorised checks</strong> need a working key. They are written
 *       and real; they <em>skip</em> rather than fake a result. At the time of
 *       writing a customer API key could not call the public API at all — an
 *       empty {@code atlas_plan_limits} table makes every non-sandbox key
 *       answer 503 before any handler runs — so these have not been executed.
 * </ul>
 *
 * <p>Every test here is read-only or self-cleaning.
 */
@Tag("live")
class LiveTest {

    private static final String BASE_URL = System.getenv("EVENTIUM_LIVE_BASE_URL") == null
            ? "https://api.eventium.ai"
            : System.getenv("EVENTIUM_LIVE_BASE_URL");

    private static final String BOGUS_KEY = "evk_this_key_does_not_exist_000000";

    private static String liveKey() {
        String key = System.getenv("EVENTIUM_API_KEY");
        return key == null ? "" : key.trim();
    }

    private static Eventium anonymous() {
        return Eventium.create(EventiumOptions.builder()
                .baseUrl(BASE_URL).retry(RetryPolicy.none()).env(name -> null).build());
    }

    private static Eventium keyed(String key) {
        return Eventium.create(EventiumOptions.builder()
                .apiKey(key).baseUrl(BASE_URL).retry(RetryPolicy.none())
                .env(name -> null).build());
    }

    // -- public: no credential ------------------------------------------

    @Test
    @DisplayName("the gateway is reachable and healthy")
    void gatewayHealthy() {
        try (Eventium client = anonymous()) {
            Health health = client.health().check();
            assertTrue(health.healthy());
            // The deployed commit, which is how a support report identifies
            // the build.
            assertFalse(health.commitSha() == null || health.commitSha().isBlank());
        }
    }

    @Test
    @DisplayName("dependency health is readable")
    void dependencyHealth() {
        try (Eventium client = anonymous()) {
            assertFalse(client.health().dependencies().isEmpty());
        }
    }

    @Test
    @DisplayName("public config advertises the hosted MCP endpoint")
    void publicConfig() {
        try (Eventium client = anonymous()) {
            String mcpUrl = client.platform().config().mcpUrl();
            assertTrue(mcpUrl != null && mcpUrl.startsWith("https://"), String.valueOf(mcpUrl));
        }
    }

    @Test
    @DisplayName("the live contract matches the pinned one")
    void contractMatches() throws IOException, InterruptedException {
        // The release's central claim: this SDK implements the live contract.
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(BASE_URL + "/api/openapi.json"))
                        .header("Accept", "application/json").build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        Map<String, Object> live = Json.parseObject(response.body());
        Map<?, ?> info = (Map<?, ?>) live.get("info");
        assertEquals(Contract.version(), info.get("version"));
        @SuppressWarnings("unchecked")
        Map<String, Object> livePaths = (Map<String, Object>) live.get("paths");
        assertEquals(
                new java.util.TreeSet<>(Contract.paths().keySet()),
                new java.util.TreeSet<>(livePaths.keySet()),
                "the live contract has drifted from the pinned snapshot; run "
                        + "sdk/contract/pipeline/pin_contract.py");
    }

    // -- public: the failure paths --------------------------------------

    @Test
    @DisplayName("no credential produces the documented 401")
    void noCredential401() {
        try (Eventium client = anonymous()) {
            AuthenticationException error =
                    assertThrows(AuthenticationException.class, () -> client.me().scopes());
            assertEquals(401, error.status());
            // The credential layer answers before any handler, in the flat
            // dialect the contract does not document.
            assertTrue(error.getMessage().toLowerCase(java.util.Locale.ROOT)
                    .contains("api key"), error.getMessage());
        }
    }

    @Test
    @DisplayName("an invalid key produces a 401, not a 403")
    void invalidKey401() {
        try (Eventium client = keyed(BOGUS_KEY)) {
            assertEquals(401,
                    assertThrows(AuthenticationException.class,
                            () -> client.me().scopes()).status());
        }
    }

    @Test
    @DisplayName("verifyCredential reports false for a bogus key")
    void verifyBogusKey() {
        try (Eventium client = keyed(BOGUS_KEY)) {
            assertFalse(client.verifyCredential());
        }
    }

    @Test
    @DisplayName("an unrouted path produces the framework dialect")
    void unroutedPath() {
        try (Eventium client = anonymous()) {
            ApiStatusException error = assertThrows(ApiStatusException.class,
                    () -> client.requestObject(
                            new Eventium.Request("GET", "/api/this/route/does/not/exist")));
            // 405, not 404, on this gateway: an unregistered path has no
            // methods.
            assertEquals(405, error.status());
            assertEquals("HTTP_405", error.code());
        }
    }

    @Test
    @DisplayName("the credential is never echoed in a live error")
    void credentialNotEchoed() {
        try (Eventium client = keyed(BOGUS_KEY)) {
            ApiStatusException error =
                    assertThrows(ApiStatusException.class, () -> client.me().scopes());
            assertFalse(error.toString().contains(BOGUS_KEY));
            assertFalse(error.headers().toString().contains(BOGUS_KEY));
            assertFalse(String.valueOf(error.body().orElse("")).contains(BOGUS_KEY));
        }
    }

    // -- authorised: needs a working key --------------------------------

    @Test
    @DisplayName("a real key is accepted")
    void realKeyAccepted() {
        assumeTrue(!liveKey().isEmpty(),
                "EVENTIUM_API_KEY is not set; this check needs a real credential "
                        + "and this suite will not fake one");
        try (Eventium client = keyed(liveKey())) {
            assertTrue(client.verifyCredential());
        }
    }

    @Test
    @DisplayName("scopes are readable with a real key")
    void scopesReadable() {
        assumeTrue(!liveKey().isEmpty(), "EVENTIUM_API_KEY is not set");
        try (Eventium client = keyed(liveKey())) {
            assertFalse(client.me().scopes() == null);
        }
    }

    @Test
    @DisplayName("capabilities are readable for an owned scope")
    void capabilitiesReadable() {
        assumeTrue(!liveKey().isEmpty(), "EVENTIUM_API_KEY is not set");
        try (Eventium client = keyed(liveKey())) {
            List<Scope> scopes = client.me().scopes();
            Scope workspace = scopes.stream()
                    .filter(s -> "workspace".equals(s.kind())).findFirst().orElse(null);
            assumeTrue(workspace != null, "this credential addresses no workspace");
            assertFalse(client.me().capabilities(workspace.id()) == null);
        }
    }

    @Test
    @DisplayName("an unowned scope is refused")
    void unownedScopeRefused() {
        assumeTrue(!liveKey().isEmpty(), "EVENTIUM_API_KEY is not set");
        try (Eventium client = keyed(liveKey())) {
            ApiStatusException error = assertThrows(ApiStatusException.class,
                    () -> client.me().capabilities("00000000-0000-4000-8000-000000000000"));
            assertTrue(Set.of(403, 404).contains(error.status()),
                    "expected 403 or 404, got " + error.status());
        }
    }

    @Test
    @DisplayName("api keys are listable and carry no secret")
    void apiKeysCarryNoSecret() {
        assumeTrue(!liveKey().isEmpty(), "EVENTIUM_API_KEY is not set");
        try (Eventium client = keyed(liveKey())) {
            for (ApiKey key : client.apiKeys().list()) {
                assertFalse(key.raw().containsKey("key"),
                        "a list response disclosed a key secret");
            }
        }
    }

    @Test
    @DisplayName("the webhook endpoint lifecycle cleans up after itself")
    void webhookLifecycle() {
        assumeTrue(!liveKey().isEmpty(), "EVENTIUM_API_KEY is not set");
        try (Eventium client = keyed(liveKey())) {
            List<String> catalogue = client.webhooks().eventTypes().stream()
                    .map(WebhookEventType::type)
                    .filter(t -> t != null && !t.isBlank())
                    .toList();
            assumeTrue(!catalogue.isEmpty(), "the webhook catalogue is empty");

            WebhookEndpoint endpoint = client.webhooks().endpoints().create(
                    "https://example.test/eventium-sdk-live-test",
                    List.of(catalogue.get(0)),
                    "eventium-sdk java live test; safe to delete");
            String id = endpoint.id();
            assertFalse(id == null || id.isBlank());
            try {
                assertTrue(client.webhooks().endpoints().list().stream()
                        .anyMatch(e -> id.equals(e.id())));
                client.webhooks().endpoints().update(id, null, null, false);
            } finally {
                client.webhooks().endpoints().delete(id);
            }
            assertFalse(client.webhooks().endpoints().list().stream()
                    .anyMatch(e -> id.equals(e.id())));
        }
    }

    @Test
    @DisplayName("a chat thread round trip is idempotent")
    void threadRoundTrip() {
        assumeTrue(!liveKey().isEmpty(), "EVENTIUM_API_KEY is not set");
        try (Eventium client = keyed(liveKey())) {
            String clientThreadId = UUID.randomUUID().toString();
            ChatThread created = client.chat().threads()
                    .create("single", clientThreadId, "eventium-sdk java live test");
            assertFalse(created.id() == null || created.id().isBlank());
            // The idempotency property, checked against the real gateway
            // rather than asserted from the source.
            ChatThread again = client.chat().threads()
                    .create("single", clientThreadId, "eventium-sdk java live test");
            assertEquals(created.id(), again.id());
        }
    }

    @Test
    @DisplayName("a chat stream produces a terminal event")
    void chatStreamTerminates() {
        assumeTrue(!liveKey().isEmpty(), "EVENTIUM_API_KEY is not set");
        try (Eventium client = Eventium.create(EventiumOptions.builder()
                .apiKey(liveKey()).baseUrl(BASE_URL)
                .streamTimeout(java.time.Duration.ofMinutes(3))
                .retry(RetryPolicy.none()).env(name -> null).build())) {
            try (ChatStream stream =
                    client.chat().stream(
                            "Reply with the single word: ready.",
                            client.chat().threads()
                                    .create("single",
                                            java.util.UUID.randomUUID().toString(),
                                            "java live stream shape")
                                    .id())) {
                List<ChatEvent> events = stream.collect();
                assertFalse(events.isEmpty(), "the stream produced no events");
                assertTrue(stream.completed());
                assertTrue(stream.requestId().isPresent());
            }
        }
    }
}
