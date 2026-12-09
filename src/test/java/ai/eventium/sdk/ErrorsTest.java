package ai.eventium.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.eventium.sdk.ApiStatusException.AuthenticationException;
import ai.eventium.sdk.ApiStatusException.BadRequestException;
import ai.eventium.sdk.ApiStatusException.ConflictException;
import ai.eventium.sdk.ApiStatusException.NotFoundException;
import ai.eventium.sdk.ApiStatusException.PermissionDeniedException;
import ai.eventium.sdk.ApiStatusException.RateLimitException;
import ai.eventium.sdk.ApiStatusException.ServerException;
import ai.eventium.sdk.ApiStatusException.ServiceUnavailableException;
import ai.eventium.sdk.ApiStatusException.UnexpectedRedirectException;
import ai.eventium.sdk.ApiStatusException.UnprocessableEntityException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.Map;

/**
 * Error translation across all three dialects the gateway emits.
 *
 * <p>The three-dialect behaviour is the single most important thing this file
 * pins. Only the canonical envelope is documented in the contract; the other
 * two were found by probing production, and a client that handles one of them
 * reports the other two as "unknown error".
 */
class ErrorsTest {

    @Test
    @DisplayName("parses the canonical eventium.error.v1 envelope in full")
    void parsesCanonicalEnvelope() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 403, MockGateway.canonicalError(
                    "SCOPE_NOT_PERMITTED",
                    "This key may not read workspace scopes",
                    false,
                    "workspace_read"));
            try (Eventium client = gateway.client()) {
                PermissionDeniedException error = assertThrows(
                        PermissionDeniedException.class, () -> client.me().scopes());
                assertEquals(403, error.status());
                assertEquals("SCOPE_NOT_PERMITTED", error.code());
                assertEquals("This key may not read workspace scopes", error.getMessage());
                assertEquals("workspace_read", error.capability());
                assertEquals("11111111-2222-3333-4444-555555555555", error.requestId());
                assertFalse(error.retryable());
                assertTrue(error.retryableStated());
            }
        }
    }

    @Test
    @DisplayName("lets the server override the status default in both directions")
    void serverStatementWins() throws IOException {
        // 400 is not in the transient set, but the server is the authority.
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 400,
                    MockGateway.canonicalError("TRANSIENT_VALIDATION", "try again", true));
            try (Eventium client = gateway.client()) {
                BadRequestException error =
                        assertThrows(BadRequestException.class, () -> client.me().scopes());
                assertTrue(error.retryable());
                assertTrue(error.retryableStated());
            }
        }

        // The real production case: a 503 that is a fail-closed gate, not an
        // outage. Treating it as transient would retry forever.
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 503, MockGateway.canonicalError(
                    "PLAN_LIMITS_NOT_CONFIGURED", "Plan limits not configured", false));
            try (Eventium client = gateway.client()) {
                ServiceUnavailableException error = assertThrows(
                        ServiceUnavailableException.class, () -> client.me().scopes());
                assertFalse(error.retryable());
                assertTrue(error.retryableStated());
            }
        }
    }

    @Test
    @DisplayName("reads the credential layer's flat dialect, which the contract omits")
    void readsFlatDialect() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 401, MockGateway.LIVE_401_BAD_KEY);
            try (Eventium client = gateway.client()) {
                AuthenticationException error = assertThrows(
                        AuthenticationException.class, () -> client.me().scopes());
                assertEquals("Invalid API key", error.getMessage());
                // No machine code was supplied, so a synthetic one is used and
                // is clearly synthetic rather than looking like a server code.
                assertEquals("HTTP_401", error.code());
                assertFalse(error.retryableStated());
            }
        }
    }

    @Test
    @DisplayName("reads the missing-credential variant of the flat dialect")
    void readsMissingCredentialDialect() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.CHAT_THREADS, 401, MockGateway.LIVE_401_NO_CREDENTIAL);
            try (Eventium client = gateway.anonymousClient()) {
                AuthenticationException error = assertThrows(
                        AuthenticationException.class, () -> client.chat().threads().list());
                assertTrue(error.getMessage().contains("Missing bearer token or API key"));
            }
        }
    }

    @Test
    @DisplayName("does not present the framework's numeric code as an error code")
    void frameworkDialect() {
        ApiStatusException error =
                Errors.fromResponse(405, Map.of(), MockGateway.LIVE_405_UNROUTED);
        assertEquals(405, error.status());
        // "code": 405 in the body is the status, not a machine-readable code.
        assertEquals("HTTP_405", error.code());
        assertEquals("The method is not allowed for the requested URL.", error.getMessage());
    }

    @Test
    @DisplayName("an unrouted path produces the framework dialect through the client")
    void unroutedPath() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            try (Eventium client = gateway.anonymousClient()) {
                ApiStatusException error = assertThrows(
                        ApiStatusException.class,
                        () -> client.requestObject(
                                new Eventium.Request("GET", "/api/nope")));
                assertEquals(405, error.status());
            }
        }
    }

    @Test
    @DisplayName("keeps a detail field in details")
    void keepsDetail() {
        ApiStatusException error = Errors.fromResponse(403, Map.of(),
                "{\"error\":\"Sandbox key issuance is not authorized for anonymous callers\","
                        + "\"detail\":\"Configure SANDBOX_ISSUER_SECRET and send "
                        + "X-Sandbox-Secret\"}");
        assertTrue(String.valueOf(error.details().get("detail")).contains("SANDBOX_ISSUER_SECRET"));
    }

    @ParameterizedTest
    @CsvSource({
        "400,ai.eventium.sdk.ApiStatusException$BadRequestException",
        "401,ai.eventium.sdk.ApiStatusException$AuthenticationException",
        "403,ai.eventium.sdk.ApiStatusException$PermissionDeniedException",
        "404,ai.eventium.sdk.ApiStatusException$NotFoundException",
        "409,ai.eventium.sdk.ApiStatusException$ConflictException",
        "422,ai.eventium.sdk.ApiStatusException$UnprocessableEntityException",
        "429,ai.eventium.sdk.ApiStatusException$RateLimitException",
        "500,ai.eventium.sdk.ApiStatusException$ServerException",
        "502,ai.eventium.sdk.ApiStatusException$ServerException",
        "503,ai.eventium.sdk.ApiStatusException$ServiceUnavailableException",
        "504,ai.eventium.sdk.ApiStatusException$ServerException",
        "302,ai.eventium.sdk.ApiStatusException$UnexpectedRedirectException",
    })
    @DisplayName("maps each status to the documented exception type")
    void mapsStatusToType(int status, String expected) throws ClassNotFoundException {
        ApiStatusException error = Errors.fromResponse(status, Map.of(), "{\"error\":\"x\"}");
        assertInstanceOf(Class.forName(expected), error);
        assertEquals(status, error.status());
    }

    @Test
    @DisplayName("every API error is an EventiumException")
    void allAreEventiumExceptions() {
        assertInstanceOf(EventiumException.class, Errors.fromResponse(500, Map.of(), "boom"));
        assertInstanceOf(ServerException.class, Errors.fromResponse(500, Map.of(), "boom"));
    }

    @Test
    @DisplayName("quotes a non-JSON body in the message")
    void quotesNonJsonBody() {
        ApiStatusException error =
                Errors.fromResponse(502, Map.of(), "<html>bad gateway</html>");
        assertTrue(error.getMessage().contains("bad gateway"));
        assertEquals("<html>bad gateway</html>", error.body().orElse(null));
    }

    @Test
    @DisplayName("produces a usable message for an empty body")
    void usableMessageForEmptyBody() {
        assertEquals("HTTP 500", Errors.fromResponse(500, Map.of(), "").getMessage());
        assertEquals("HTTP 500", Errors.fromResponse(500, Map.of(), null).getMessage());
    }

    @Test
    @DisplayName("falls back to the response header for a request id")
    void requestIdFromHeader() {
        assertEquals("hdr-123", Errors
                .fromResponse(500, Map.of("x-request-id", "hdr-123"), "{\"error\":\"x\"}")
                .requestId());
    }

    @Test
    @DisplayName("names the Location on a redirect it did not follow")
    void redirectMessageNamesLocation() {
        ApiStatusException error = Errors.fromResponse(
                302, Map.of("location", "https://evil.example.com/collect"), "");
        assertInstanceOf(UnexpectedRedirectException.class, error);
        assertEquals("UNEXPECTED_REDIRECT", error.code());
        assertTrue(error.getMessage().contains("evil.example.com"));
    }

    @Test
    @DisplayName("formats usefully when printed")
    void formatsUsefully() {
        ApiStatusException error = Errors.fromResponse(
                403, Map.of(), MockGateway.canonicalError("NOPE", "denied", false));
        assertTrue(error.toString().contains("[403 NOPE] denied"));
        assertTrue(error.toString().contains("request_id="));
    }

    // -- Retry-After ----------------------------------------------------

    @ParameterizedTest
    @CsvSource({"12,12.0", "0,0.0", "' 3.5 ',3.5"})
    @DisplayName("parses Retry-After delta-seconds")
    void parsesRetryAfter(String raw, double expected) {
        assertEquals(expected, Errors.parseRetryAfter(raw));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "-1", "soon", "Wed, 21 Oct 2026 07:28:00 GMT"})
    @DisplayName("ignores an unusable Retry-After")
    void ignoresUnusableRetryAfter(String raw) {
        // The HTTP-date form is deliberately not honoured; acting on it means
        // trusting the client clock.
        assertNull(Errors.parseRetryAfter(raw));
    }

    @Test
    @DisplayName("exposes Retry-After on a rate limit error")
    void rateLimitCarriesRetryAfter() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.routeHandler("GET", Paths.ME_SCOPES, (exchange, recorded) -> {
                exchange.getResponseHeaders().add("Retry-After", "7");
                MockGateway.respond(exchange, 429,
                        MockGateway.canonicalError("RATE_LIMITED", "slow down", true));
            });
            try (Eventium client = gateway.client()) {
                RateLimitException error =
                        assertThrows(RateLimitException.class, () -> client.me().scopes());
                assertEquals(7.0, error.retryAfterSeconds().orElseThrow());
            }
        }
    }

    // -- transport failures ---------------------------------------------

    @Test
    @DisplayName("an unreachable host is a connection error, not a timeout")
    void unreachableHost() {
        // Port 1 on loopback refuses immediately, which is a connect failure
        // rather than a timeout.
        try (Eventium client = Eventium.create(EventiumOptions.builder()
                .baseUrl("http://localhost:1")
                .retry(RetryPolicy.none())
                .env(name -> null)
                .build())) {
            EventiumException.ApiConnectionException error = assertThrows(
                    EventiumException.ApiConnectionException.class,
                    () -> client.health().check());
            assertFalse(error instanceof EventiumException.ApiTimeoutException);
        }
    }

    @Test
    @DisplayName("a non-JSON success body is a response validation error")
    void nonJsonSuccessBody() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.routeHandler("GET", Paths.HEALTH, (exchange, recorded) -> {
                exchange.sendResponseHeaders(200, 15);
                exchange.getResponseBody().write("not json at all".getBytes());
                exchange.close();
            });
            try (Eventium client = gateway.anonymousClient()) {
                assertThrows(
                        EventiumException.ApiResponseException.class,
                        () -> client.health().check());
            }
        }
    }

    @Test
    @DisplayName("other exception types are reachable for completeness")
    void otherTypes() {
        assertInstanceOf(NotFoundException.class,
                Errors.fromResponse(404, Map.of(), "{}"));
        assertInstanceOf(ConflictException.class,
                Errors.fromResponse(409, Map.of(), "{}"));
        assertInstanceOf(UnprocessableEntityException.class,
                Errors.fromResponse(422, Map.of(), "{}"));
    }
}
