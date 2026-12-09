package ai.eventium.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import java.util.logging.StreamHandler;

/** Secret redaction, and the properties that keep a credential out of output. */
class SecurityTest {

    @Test
    @DisplayName("mask keeps a prefix and a length but not the secret")
    void maskKeepsPrefixAndLength() {
        String masked = Redaction.mask("evk_live_abcdefghijklmnop");
        assertTrue(masked.startsWith("evk_"), masked);
        assertFalse(masked.contains("abcdefghijklmnop"));
        // The length is kept because "my key is 0 characters long" is the most
        // common cause of a 401 and cannot be read off a blanked value.
        assertTrue(masked.contains("len=25"), masked);
    }

    @Test
    @DisplayName("mask distinguishes absent from empty and never leaks a short secret")
    void maskEdgeCases() {
        assertEquals("[REDACTED]", Redaction.mask(null));
        assertEquals("[empty]", Redaction.mask(""));
        assertFalse(Redaction.mask("abc").contains("abc"));
    }

    @Test
    @DisplayName("credential headers are redacted and the rest stay readable")
    void redactsHeaders() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Api-Key", "evk_secret_value_here");
        headers.put("Authorization", "Bearer jwt.secret.value");
        headers.put("Cookie", "session=abc");
        headers.put("X-CSRF-Token", "csrf-abc");
        headers.put("Content-Type", "application/json");
        headers.put("X-Tenant", "acme");

        Map<String, String> redacted = Redaction.headers(headers);
        String text = redacted.toString();
        assertFalse(text.contains("evk_secret_value_here"));
        assertFalse(text.contains("jwt.secret.value"));
        assertFalse(text.contains("session=abc"));
        assertFalse(text.contains("csrf-abc"));
        // Non-secret headers are untouched, or the log becomes useless.
        assertEquals("application/json", redacted.get("Content-Type"));
        assertEquals("acme", redacted.get("X-Tenant"));
    }

    @Test
    @DisplayName("header redaction is case-insensitive")
    void redactionIsCaseInsensitive() {
        assertFalse(Redaction.headers(Map.of("x-api-key", "s3cret")).toString()
                .contains("s3cret"));
        assertFalse(Redaction.headers(Map.of("AUTHORIZATION", "s3cret")).toString()
                .contains("s3cret"));
    }

    @Test
    @DisplayName("secret body fields are redacted at any depth")
    void redactsBodyFields() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "ci-key");
        body.put("key", "evk_returned_secret");
        body.put("nested", Map.of(
                "password", "hunter2",
                "list", List.of(Map.of("access_token", "zzzz-token-value"))));
        body.put("safe", "visible");

        String text = Redaction.body(body).toString();
        assertFalse(text.contains("evk_returned_secret"));
        assertFalse(text.contains("hunter2"));
        assertFalse(text.contains("zzzz-token-value"));
        assertTrue(text.contains("ci-key"));
        assertTrue(text.contains("visible"));
    }

    @Test
    @DisplayName("body redaction bounds nesting rather than recursing forever")
    void boundsNesting() {
        Map<String, Object> deep = new LinkedHashMap<>();
        Map<String, Object> node = deep;
        for (int i = 0; i < 20; i++) {
            Map<String, Object> child = new LinkedHashMap<>();
            node.put("child", child);
            node = child;
        }
        assertTrue(Redaction.body(deep).toString().contains("truncated"));
    }

    @Test
    @DisplayName("debug logging never writes the credential")
    void loggingIsRedacted() throws IOException {
        Logger logger = Logger.getLogger("ai.eventium.sdk");
        Level originalLevel = logger.getLevel();
        boolean originalUseParent = logger.getUseParentHandlers();
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        Handler handler = new StreamHandler(captured, new SimpleFormatter()) {
            @Override
            public synchronized void publish(LogRecord record) {
                super.publish(record);
                flush();
            }
        };
        handler.setLevel(Level.ALL);
        logger.addHandler(handler);
        logger.setLevel(Level.FINE);
        logger.setUseParentHandlers(false);
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 200, "{\"scopes\":[]}");
            try (Eventium client = Eventium.create(EventiumOptions.builder()
                    .apiKey("evk_the_secret_in_logs")
                    .baseUrl(gateway.baseUrl())
                    .retry(RetryPolicy.none())
                    .env(name -> null)
                    .build())) {
                client.me().scopes();
            }
        } finally {
            handler.flush();
            logger.removeHandler(handler);
            logger.setLevel(originalLevel);
            logger.setUseParentHandlers(originalUseParent);
        }
        String output = captured.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(output.contains("eventium request"), "expected request logging: " + output);
        assertFalse(output.contains("evk_the_secret_in_logs"), output);
        assertTrue(output.toLowerCase(java.util.Locale.ROOT).contains("x-api-key"), output);
    }

    @Test
    @DisplayName("exception text and headers never echo the credential")
    void exceptionsAreRedacted() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("GET", Paths.ME_SCOPES, 401, MockGateway.LIVE_401_BAD_KEY);
            try (Eventium client = Eventium.create(EventiumOptions.builder()
                    .apiKey("evk_the_secret_in_errors")
                    .baseUrl(gateway.baseUrl())
                    .retry(RetryPolicy.none())
                    .env(name -> null)
                    .build())) {
                ApiStatusException error = org.junit.jupiter.api.Assertions.assertThrows(
                        ApiStatusException.class, () -> client.me().scopes());
                assertFalse(error.toString().contains("evk_the_secret_in_errors"));
                assertFalse(error.headers().toString().contains("evk_the_secret_in_errors"));
                assertFalse(String.valueOf(error.body().orElse(""))
                        .contains("evk_the_secret_in_errors"));
            }
        }
    }

    @Test
    @DisplayName("the redaction lists are not empty, which would silently disable it")
    void listsArePopulated() {
        assertTrue(Redaction.SECRET_HEADERS.contains("x-api-key"));
        assertTrue(Redaction.SECRET_HEADERS.contains("authorization"));
        assertTrue(Redaction.SECRET_BODY_KEYS.contains("key"));
        assertTrue(Redaction.SECRET_BODY_KEYS.contains("password"));
        assertEquals(7, Redaction.SECRET_HEADERS.size());
        assertEquals(14, Redaction.SECRET_BODY_KEYS.size());
    }

    @Test
    @DisplayName("no credential-shaped literal is embedded in the package")
    void noEmbeddedCredentials() throws IOException {
        // The shipped jar must contain no key and no service-role credential.
        java.nio.file.Path source = java.nio.file.Path.of("src/main/java/ai/eventium/sdk");
        java.util.regex.Pattern suspicious = java.util.regex.Pattern.compile(
                "evk_[A-Za-z0-9]{8,}|service_role|SUPABASE_SERVICE_ROLE");
        List<String> offenders = new java.util.ArrayList<>();
        try (var files = java.nio.file.Files.walk(source)) {
            files.filter(p -> p.toString().endsWith(".java")).forEach(p -> {
                try {
                    if (suspicious.matcher(java.nio.file.Files.readString(p)).find()) {
                        offenders.add(p.toString());
                    }
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
        }
        assertTrue(offenders.isEmpty(), "possible embedded credential in " + offenders);
    }
}
