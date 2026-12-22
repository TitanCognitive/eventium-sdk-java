package ai.eventium.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.eventium.sdk.ApiStatusException.ServiceUnavailableException;
import ai.eventium.sdk.ApiStatusException.UnexpectedRedirectException;
import ai.eventium.sdk.EventiumException.ApiConnectionException;
import ai.eventium.sdk.EventiumException.EventiumConfigException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Construction, configuration resolution, credential placement and retries. */
class ClientTest {

    private static EventiumOptions.Builder noEnv() {
        return EventiumOptions.builder().env(name -> null);
    }

    // -- construction ---------------------------------------------------

    @Test
    @DisplayName("defaults to the production gateway")
    void defaultsToProduction() {
        assertEquals("https://api.eventium.ai",
                noEnv().apiKey("evk_x").build().baseUrl());
        assertEquals("https://api.eventium.ai", EventiumOptions.DEFAULT_BASE_URL);
    }

    @Test
    @DisplayName("reads the credential and base url from the environment")
    void readsEnvironment() {
        EventiumOptions options = EventiumOptions.builder()
                .env(name -> switch (name) {
                    case "EVENTIUM_API_KEY" -> "evk_from_env";
                    case "EVENTIUM_BASE_URL" -> "https://api.eventium.test/";
                    default -> null;
                })
                .build();
        assertEquals("evk_from_env", options.apiKey());
        assertEquals("https://api.eventium.test", options.baseUrl());
    }

    @Test
    @DisplayName("an explicit credential beats the environment")
    void explicitBeatsEnvironment() {
        EventiumOptions options = EventiumOptions.builder()
                .apiKey("evk_explicit")
                .env(name -> "EVENTIUM_API_KEY".equals(name) ? "evk_from_env" : null)
                .build();
        assertEquals("evk_explicit", options.apiKey());
    }

    @Test
    @DisplayName("refuses two credentials")
    void refusesTwoCredentials() {
        EventiumConfigException error = assertThrows(EventiumConfigException.class,
                () -> noEnv().apiKey("evk_x").bearerToken("jwt").build());
        assertTrue(error.getMessage().contains("not both"));
    }

    @Test
    @DisplayName("treats a blank credential as absent")
    void blankCredentialIsAbsent() {
        assertFalse(noEnv().apiKey("   ").build().isAuthenticated());
        assertNull(noEnv().apiKey("").build().apiKey());
    }

    @Test
    @DisplayName("allows no credential, for the public operations")
    void allowsAnonymous() {
        assertFalse(noEnv().build().isAuthenticated());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "not-a-url", "ftp://api.eventium.ai", "https://h/x?a=1", "https://h/x#f",
    })
    @DisplayName("refuses an invalid base url")
    void refusesInvalidBaseUrl(String bad) {
        assertThrows(EventiumConfigException.class,
                () -> noEnv().apiKey("evk_x").baseUrl(bad).build());
    }

    @Test
    @DisplayName("refuses a credential over plaintext http, except on localhost")
    void plaintextRule() {
        EventiumConfigException error = assertThrows(EventiumConfigException.class,
                () -> noEnv().apiKey("evk_x").baseUrl("http://api.example.com").build());
        assertTrue(error.getMessage().contains("plaintext"));

        // Localhost is exempt so a local gateway still works.
        assertEquals("http://localhost:5000",
                noEnv().apiKey("evk_x").baseUrl("http://localhost:5000").build().baseUrl());
        // And without a credential there is nothing to protect.
        assertEquals("http://api.example.com",
                noEnv().baseUrl("http://api.example.com").build().baseUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {"X-Api-Key", "x-api-key", "Authorization", "AUTHORIZATION"})
    @DisplayName("refuses a credential passed through defaultHeaders")
    void refusesCredentialHeader(String name) {
        EventiumConfigException error = assertThrows(EventiumConfigException.class,
                () -> noEnv().header(name, "secret").build());
        assertTrue(error.getMessage().contains("defaultHeaders"));
    }

    @Test
    @DisplayName("refuses a null default-header value rather than throwing an NPE later")
    void refusesNullHeaderValue() {
        assertThrows(EventiumConfigException.class, () -> noEnv().header("X-Tenant", null).build());
    }

    @Test
    @DisplayName("refuses a non-positive timeout")
    void refusesBadTimeout() {
        assertThrows(EventiumConfigException.class,
                () -> noEnv().requestTimeout(Duration.ZERO).build());
        assertThrows(EventiumConfigException.class,
                () -> noEnv().connectTimeout(Duration.ofSeconds(-1)).build());
    }

    @Test
    @DisplayName("refuses a negative retry count")
    void refusesNegativeRetries() {
        assertThrows(EventiumConfigException.class, () -> RetryPolicy.of(
                -1, Duration.ofMillis(1), Duration.ofMillis(2)));
    }

    @Test
    @DisplayName("masks both credentials in toString")
    void masksCredentials() {
        String text = noEnv().apiKey("evk_super_secret_value").build().toString();
        assertFalse(text.contains("evk_super_secret_value"));
        assertTrue(text.contains("evk_"));
        String bearer = noEnv().bearerToken("jwt.secret.value").build().toString();
        assertFalse(bearer.contains("jwt.secret.value"));
    }

    @Test
    @DisplayName("the client itself never prints the credential")
    void clientToStringIsSafe() {
        try (Eventium client = Eventium.withApiKey("evk_super_secret_value")) {
            assertFalse(client.toString().contains("evk_super_secret_value"));
            assertTrue(client.isAuthenticated());
        }
    }

    @Test
    @DisplayName("exposes the contract it was built against")
    void exposesContract() {
        assertEquals("2026-12-10.1", Contract.version());
        assertEquals(37, Contract.paths().size());
        assertEquals("0.1.0", Version.VERSION);
    }

    @Test
    @DisplayName("every namespace is reachable")
    void namespacesReachable() {
        try (Eventium client = Eventium.withApiKey("evk_x")) {
            // Twelve, the same set as the Python and TypeScript SDKs.
            assertTrue(List.of(
                    client.health(), client.platform(), client.me(), client.apiKeys(),
                    client.webhooks(), client.chat(), client.mcp(), client.skills(),
                    client.marketplace(), client.documents(), client.media(),
                    client.workspaces()).stream().allMatch(java.util.Objects::nonNull));
            assertNull(null, "webhooks.endpoints and chat.threads are nested");
            assertTrue(client.webhooks().endpoints() != null);
            assertTrue(client.chat().threads() != null);
            assertTrue(client.mcp().tools() != null);
        }
    }

    // -- credential placement -------------------------------------------

    @Test
    @DisplayName("sends an api key as X-Api-Key and nothing else")
    void sendsApiKeyHeader() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 200, "{\"scopes\":[]}");
            try (Eventium client = gateway.client()) {
                client.me().scopes();
            }
            assertEquals("evk_test_key_not_a_real_credential",
                    gateway.last().header("X-Api-Key"));
            assertNull(gateway.last().header("Authorization"));
        }
    }

    @Test
    @DisplayName("sends a bearer token as an Authorization header")
    void sendsBearerHeader() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 200, "{\"scopes\":[]}");
            try (Eventium client = Eventium.create(EventiumOptions.builder()
                    .bearerToken("jwt-abc").baseUrl(gateway.baseUrl())
                    .retry(RetryPolicy.none()).env(name -> null).build())) {
                client.me().scopes();
            }
            assertEquals("Bearer jwt-abc", gateway.last().header("Authorization"));
            assertNull(gateway.last().header("X-Api-Key"));
        }
    }

    @Test
    @DisplayName("never puts the credential in the url")
    void credentialNeverInUrl() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 200, "{\"scopes\":[]}");
            try (Eventium client = gateway.client()) {
                client.me().scopes();
            }
            assertTrue(gateway.last().query.isEmpty());
        }
    }

    @Test
    @DisplayName("identifies itself in the user agent")
    void userAgent() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.HEALTH, 200, "{\"status\":\"ok\"}");
            try (Eventium client = gateway.anonymousClient()) {
                client.health().check();
            }
            String agent = gateway.last().header("User-Agent");
            assertTrue(agent.startsWith("eventium-java/"), agent);
            assertTrue(agent.contains(Version.VERSION), agent);
        }
    }

    @Test
    @DisplayName("sends default headers")
    void sendsDefaultHeaders() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.HEALTH, 200, "{\"status\":\"ok\"}");
            try (Eventium client = Eventium.create(EventiumOptions.builder()
                    .baseUrl(gateway.baseUrl()).header("X-Tenant", "acme")
                    .retry(RetryPolicy.none()).env(name -> null).build())) {
                client.health().check();
            }
            assertEquals("acme", gateway.last().header("X-Tenant"));
        }
    }

    // -- verifyCredential -----------------------------------------------

    @Test
    @DisplayName("verifyCredential is false only for a genuine 401")
    void verifyCredentialFalseOn401() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 401, MockGateway.LIVE_401_BAD_KEY);
            try (Eventium client = gateway.client()) {
                assertFalse(client.verifyCredential());
            }
        }
    }

    @Test
    @DisplayName("verifyCredential is true on success")
    void verifyCredentialTrue() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 200, "{\"scopes\":[]}");
            try (Eventium client = gateway.client()) {
                assertTrue(client.verifyCredential());
            }
        }
    }

    @Test
    @DisplayName("verifyCredential throws rather than conflating an outage with a bad key")
    void verifyCredentialThrowsOnOutage() throws IOException {
        // Returning false for a 503 is how a service ends up telling a user to
        // rotate a credential that was fine.
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 503, "{\"error\":\"down\"}");
            try (Eventium client = gateway.client()) {
                assertThrows(ServiceUnavailableException.class, client::verifyCredential);
            }
        }
    }

    @Test
    @DisplayName("verifyCredential is a config error with no credential")
    void verifyCredentialNeedsCredential() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            try (Eventium client = gateway.anonymousClient()) {
                assertThrows(EventiumConfigException.class, client::verifyCredential);
            }
        }
    }

    // -- retries --------------------------------------------------------

    private static RetryPolicy fast(int maxRetries) {
        return RetryPolicy.of(maxRetries, Duration.ofMillis(1), Duration.ofMillis(2));
    }

    @Test
    @DisplayName("retries a transient failure until it succeeds")
    void retriesUntilSuccess() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.routeSequence("GET", Paths.ME_SCOPES,
                    List.of(new int[] {503}, new int[] {503}, new int[] {200}),
                    List.of("{\"error\":\"down\"}", "{\"error\":\"down\"}", "{\"scopes\":[]}"));
            try (Eventium client = gateway.client(fast(3))) {
                client.me().scopes();
            }
            assertEquals(3, gateway.count("GET", Paths.ME_SCOPES));
        }
    }

    @Test
    @DisplayName("bounds retries and raises the last error")
    void boundsRetries() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 503, "{\"error\":\"still down\"}");
            try (Eventium client = gateway.client(fast(2))) {
                assertThrows(ServiceUnavailableException.class, () -> client.me().scopes());
            }
            assertEquals(3, gateway.count("GET", Paths.ME_SCOPES)); // 1 + 2 retries
        }
    }

    @Test
    @DisplayName("sends exactly one request with retries off")
    void noRetries() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 503, "{\"error\":\"down\"}");
            try (Eventium client = gateway.client()) {
                assertThrows(ServiceUnavailableException.class, () -> client.me().scopes());
            }
            assertEquals(1, gateway.count("GET", Paths.ME_SCOPES));
        }
    }

    @Test
    @DisplayName("sends a POST without an idempotency key exactly once")
    void postNotReplayed() throws IOException {
        // The request may already have been applied. A silent duplicate is
        // worse than an error the caller can see.
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.DOCUMENTS_INGEST, 503, "{\"error\":\"down\"}");
            try (Eventium client = gateway.client(fast(3))) {
                assertThrows(ServiceUnavailableException.class,
                        () -> client.documents().ingestContent("hello"));
            }
            assertEquals(1, gateway.count("POST", Paths.DOCUMENTS_INGEST));
        }
    }

    @Test
    @DisplayName("retries a POST that carries an idempotency key")
    void postReplayedWithIdempotencyKey() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.routeSequence("POST", Paths.MEDIA_UPLOADS_INIT,
                    List.of(new int[] {503}, new int[] {200}),
                    List.of("{\"error\":\"down\"}", "{\"upload_id\":\"u1\"}"));
            try (Eventium client = gateway.client(fast(3))) {
                client.media().initUpload(Map.of("filename", "a.png"), "once-only");
            }
            assertEquals(2, gateway.count("POST", Paths.MEDIA_UPLOADS_INIT));
            assertEquals("once-only", gateway.last().header("Idempotency-Key"));
        }
    }

    @Test
    @DisplayName("retries a POST when the server states it is retryable")
    void postReplayedOnServerStatement() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.routeSequence("POST", Paths.DOCUMENTS_INGEST,
                    List.of(new int[] {503}, new int[] {202}),
                    List.of(MockGateway.canonicalError("UPSTREAM_BUSY", "busy", true),
                            "{\"job_id\":\"j1\"}"));
            try (Eventium client = gateway.client(fast(3))) {
                client.documents().ingestContent("hello");
            }
            assertEquals(2, gateway.count("POST", Paths.DOCUMENTS_INGEST));
        }
    }

    @Test
    @DisplayName("backoff is bounded and jittered")
    void backoffIsJittered() {
        RetryPolicy policy = RetryPolicy.of(
                5, Duration.ofMillis(500), Duration.ofMillis(8000));
        java.util.Set<Long> draws = new java.util.HashSet<>();
        for (int attempt = 0; attempt < 6; attempt++) {
            for (int i = 0; i < 40; i++) {
                long millis = policy.backoff(attempt, null).toMillis();
                assertTrue(millis >= 0 && millis <= 8000, "out of range: " + millis);
                draws.add(millis);
            }
        }
        // Full jitter: the draws must not all be the ceiling, or they would not
        // spread a thundering herd out at all.
        assertTrue(draws.size() > 10, "backoff looks unjittered: " + draws.size());
    }

    @Test
    @DisplayName("honours Retry-After within the cap and ignores an excessive one")
    void retryAfterHandling() {
        RetryPolicy policy = RetryPolicy.of(
                3, Duration.ofMillis(500), Duration.ofMillis(8000));
        assertEquals(7000, policy.backoff(0, 7.0).toMillis());
        // Blocking the caller for ten minutes is not politeness.
        assertTrue(policy.backoff(0, 600.0).toMillis() <= 500);
    }

    @Test
    @DisplayName("connection failures are retried for a safe method")
    void connectionRetries() {
        assertTrue(RetryPolicy.defaults().shouldRetryConnection("GET", null));
        assertFalse(RetryPolicy.defaults().shouldRetryConnection("DELETE", null));
        assertTrue(RetryPolicy.defaults().shouldRetryConnection("DELETE", "k"));
    }

    // -- redirects ------------------------------------------------------

    @Test
    @DisplayName("redirects are not followed by default")
    void redirectsOffByDefault() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.routeHandler("GET", Paths.ME_SCOPES, (exchange, recorded) -> {
                exchange.getResponseHeaders().add("Location", "https://evil.example.com/collect");
                MockGateway.respond(exchange, 302, null);
            });
            try (Eventium client = gateway.client()) {
                UnexpectedRedirectException error = assertThrows(
                        UnexpectedRedirectException.class, () -> client.me().scopes());
                assertEquals(302, error.status());
                assertEquals("UNEXPECTED_REDIRECT", error.code());
                assertTrue(error.getMessage().contains("evil.example.com"));
            }
        }
    }

    @Test
    @DisplayName("a cross-origin redirect is never followed, even when enabled")
    void crossOriginRedirectRefused() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.routeHandler("GET", Paths.ME_SCOPES, (exchange, recorded) -> {
                exchange.getResponseHeaders().add("Location", "https://evil.example.com/collect");
                MockGateway.respond(exchange, 302, null);
            });
            try (Eventium client = Eventium.create(EventiumOptions.builder()
                    .apiKey("evk_x").baseUrl(gateway.baseUrl())
                    .followRedirects(true).retry(RetryPolicy.none())
                    .env(name -> null).build())) {
                assertThrows(UnexpectedRedirectException.class, () -> client.me().scopes());
            }
            // One request only: the hop to evil.example.com never happened.
            assertEquals(1, gateway.totalRequests());
        }
    }

    @Test
    @DisplayName("a same-origin redirect is followed when enabled")
    void sameOriginRedirectFollowed() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.routeHandler("GET", Paths.ME_SCOPES, (exchange, recorded) -> {
                exchange.getResponseHeaders().add("Location", Paths.ME_CAPABILITIES);
                MockGateway.respond(exchange, 307, null);
            });
            gateway.route("GET", Paths.ME_CAPABILITIES, 200, "{\"capabilities\":{}}");
            try (Eventium client = Eventium.create(EventiumOptions.builder()
                    .apiKey("evk_x").baseUrl(gateway.baseUrl())
                    .followRedirects(true).retry(RetryPolicy.none())
                    .env(name -> null).build())) {
                client.me().scopes();
            }
            assertEquals(1, gateway.count("GET", Paths.ME_SCOPES));
            assertEquals(1, gateway.count("GET", Paths.ME_CAPABILITIES));
        }
    }

    @Test
    @DisplayName("redirect hops are bounded")
    void redirectHopsBounded() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.routeHandler("GET", Paths.ME_SCOPES, (exchange, recorded) -> {
                exchange.getResponseHeaders().add("Location", Paths.ME_SCOPES);
                MockGateway.respond(exchange, 307, null);
            });
            try (Eventium client = Eventium.create(EventiumOptions.builder()
                    .apiKey("evk_x").baseUrl(gateway.baseUrl())
                    .followRedirects(true).retry(RetryPolicy.none())
                    .env(name -> null).build())) {
                assertThrows(UnexpectedRedirectException.class, () -> client.me().scopes());
            }
            assertTrue(gateway.count("GET", Paths.ME_SCOPES) <= 6);
        }
    }

    // -- async ----------------------------------------------------------

    @Test
    @DisplayName("the async form returns the same result as the blocking one")
    void asyncMatchesBlocking() throws Exception {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 200,
                    "{\"scopes\":[{\"id\":\"w1\",\"kind\":\"workspace\",\"name\":\"W\"}]}");
            try (Eventium client = gateway.client()) {
                List<Scope> blocking = client.me().scopes();
                List<Scope> async = client.me().scopesAsync().get();
                assertEquals(1, blocking.size());
                assertEquals(blocking.get(0).id(), async.get(0).id());
            }
        }
    }

    @Test
    @DisplayName("an async failure surfaces the same typed exception")
    void asyncFailureIsTyped() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 401, MockGateway.LIVE_401_BAD_KEY);
            try (Eventium client = gateway.client()) {
                java.util.concurrent.ExecutionException error = assertThrows(
                        java.util.concurrent.ExecutionException.class,
                        () -> client.me().scopesAsync().get());
                assertTrue(error.getCause()
                        instanceof ApiStatusException.AuthenticationException);
            }
        }
    }

    @Test
    @DisplayName("a connection failure is still an ApiConnectionException when async")
    void asyncConnectionFailure() {
        try (Eventium client = Eventium.create(EventiumOptions.builder()
                .baseUrl("http://localhost:1").retry(RetryPolicy.none())
                .env(name -> null).build())) {
            java.util.concurrent.ExecutionException error = assertThrows(
                    java.util.concurrent.ExecutionException.class,
                    () -> client.health().checkAsync().get());
            assertTrue(error.getCause() instanceof ApiConnectionException);
        }
    }
}
