package ai.eventium.sdk;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A contract-checked mock of the Eventium gateway, on a real socket.
 *
 * <p>A real {@link HttpServer} rather than a stubbed transport, because the
 * client uses the JDK's {@code HttpClient} and the parts most worth testing —
 * header handling, redirects, timeouts, chunked NDJSON bodies — only behave
 * realistically over an actual connection. It is JDK-only, so this costs no
 * dependency.
 *
 * <p>Two properties make it worth trusting:
 *
 * <ul>
 *   <li>routes are <strong>checked against the pinned contract</strong> when
 *       registered, so a test cannot assert behaviour for an operation
 *       Eventium does not publish;
 *   <li>its error bodies are the <strong>three dialects observed live on
 *       2026-11-11</strong>, copied from the Python SDK's evidence file, not
 *       invented.
 * </ul>
 */
final class MockGateway implements AutoCloseable {

    /** Recorded live: the credential layer answers before any handler runs. */
    static final String LIVE_401_NO_CREDENTIAL =
            "{\"error\":\"Missing bearer token or API key\"}";
    static final String LIVE_401_BAD_KEY = "{\"error\":\"Invalid API key\"}";
    static final String LIVE_405_UNROUTED =
            "{\"code\":405,\"message\":\"The method is not allowed for the requested URL.\","
                    + "\"response\":\"ERROR\"}";

    private final HttpServer server;
    private final Map<String, Handler> routes = new ConcurrentHashMap<>();
    private final List<Recorded> requests = new ArrayList<>();
    private final boolean enforceContract;

    interface Handler {
        void handle(HttpExchange exchange, Recorded recorded) throws IOException;
    }

    /** One request the mock received, kept for assertions. */
    static final class Recorded {
        String method;
        String path;
        Map<String, String> query = new LinkedHashMap<>();
        Map<String, String> headers = new LinkedHashMap<>();
        String rawBody;

        Map<String, Object> body() {
            return rawBody == null || rawBody.isBlank() ? Map.of() : Json.parseObject(rawBody);
        }

        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }

    MockGateway() throws IOException {
        this(true);
    }

    MockGateway(boolean enforceContract) throws IOException {
        this.enforceContract = enforceContract;
        // Port 0 so parallel test classes cannot collide, and loopback only so
        // a test server is never reachable from the network.
        this.server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        this.server.createContext("/", this::dispatch);
        this.server.setExecutor(null);
        this.server.start();
    }

    String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    private void assertPublished(String contractPath) {
        if (!enforceContract) {
            return;
        }
        if (!Contract.paths().containsKey(contractPath)) {
            throw new AssertionError(
                    contractPath + " is not in the pinned Eventium contract; a test must not "
                            + "assert behaviour for an unpublished operation");
        }
    }

    MockGateway route(String method, String path, int status, String json) {
        return route(method, path, status, json, path);
    }

    /** Register a fixed response. {@code contractPath} is the templated form. */
    MockGateway route(
            String method, String path, int status, String json, String contractPath) {
        assertPublished(contractPath);
        routes.put(key(method, path), (exchange, recorded) -> respond(exchange, status, json));
        return this;
    }

    /**
     * Responses consumed one per call, the last repeating.
     *
     * <p>Used by the retry tests: "fail, fail, then succeed" is the only way to
     * prove a retry actually happened rather than being configured.
     */
    MockGateway routeSequence(
            String method, String path, List<int[]> statuses, List<String> bodies) {
        assertPublished(path);
        AtomicInteger index = new AtomicInteger();
        routes.put(key(method, path), (exchange, recorded) -> {
            int i = Math.min(index.getAndIncrement(), statuses.size() - 1);
            respond(exchange, statuses.get(i)[0], bodies.get(i));
        });
        return this;
    }

    MockGateway routeHandler(String method, String path, Handler handler) {
        return routeHandler(method, path, handler, path);
    }

    MockGateway routeHandler(
            String method, String path, Handler handler, String contractPath) {
        assertPublished(contractPath);
        routes.put(key(method, path), handler);
        return this;
    }

    private static String key(String method, String path) {
        return method.toUpperCase(Locale.ROOT) + " " + path;
    }

    private void dispatch(HttpExchange exchange) throws IOException {
        Recorded recorded = new Recorded();
        recorded.method = exchange.getRequestMethod().toUpperCase(Locale.ROOT);
        recorded.path = exchange.getRequestURI().getPath();
        String rawQuery = exchange.getRequestURI().getRawQuery();
        if (rawQuery != null) {
            for (String pair : rawQuery.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    recorded.query.put(
                            java.net.URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                            java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                }
            }
        }
        exchange.getRequestHeaders().forEach((name, values) ->
                recorded.headers.put(
                        name.toLowerCase(Locale.ROOT),
                        values.isEmpty() ? "" : values.get(0)));
        recorded.rawBody = new String(
                exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

        synchronized (requests) {
            requests.add(recorded);
        }

        Handler handler = routes.get(key(recorded.method, recorded.path));
        if (handler == null) {
            // Mirrors the real gateway: an unrouted path is 405, not 404.
            respond(exchange, 405, LIVE_405_UNROUTED);
            return;
        }
        handler.handle(exchange, recorded);
    }

    static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] payload = json == null ? new byte[0] : json.getBytes(StandardCharsets.UTF_8);
        if (json != null) {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
        }
        exchange.sendResponseHeaders(status, payload.length == 0 ? -1 : payload.length);
        if (payload.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        } else {
            exchange.close();
        }
    }

    /** Send an NDJSON body, optionally split so a chunk lands mid-object. */
    static void respondNdjson(HttpExchange exchange, String text, int chunkSize)
            throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "application/x-ndjson");
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            if (chunkSize <= 0) {
                out.write(bytes);
                out.flush();
                return;
            }
            for (int i = 0; i < bytes.length; i += chunkSize) {
                out.write(bytes, i, Math.min(chunkSize, bytes.length - i));
                out.flush();
            }
        }
    }

    Recorded last() {
        synchronized (requests) {
            if (requests.isEmpty()) {
                throw new AssertionError("no request was recorded");
            }
            return requests.get(requests.size() - 1);
        }
    }

    int count(String method, String path) {
        synchronized (requests) {
            int total = 0;
            for (Recorded recorded : requests) {
                if (recorded.method.equals(method.toUpperCase(Locale.ROOT))
                        && recorded.path.equals(path)) {
                    total++;
                }
            }
            return total;
        }
    }

    int totalRequests() {
        synchronized (requests) {
            return requests.size();
        }
    }

    /** A client pointed at this mock, with retries off unless asked for. */
    Eventium client() {
        return client(RetryPolicy.none());
    }

    Eventium client(RetryPolicy retry) {
        return Eventium.create(EventiumOptions.builder()
                .apiKey("evk_test_key_not_a_real_credential")
                .baseUrl(baseUrl())
                .retry(retry)
                .env(name -> null)
                .build());
    }

    /** An unauthenticated client, for the public operations. */
    Eventium anonymousClient() {
        return Eventium.create(EventiumOptions.builder()
                .baseUrl(baseUrl())
                .retry(RetryPolicy.none())
                .env(name -> null)
                .build());
    }

    static String canonicalError(String code, String message, boolean retryable) {
        return canonicalError(code, message, retryable, null);
    }

    static String canonicalError(
            String code, String message, boolean retryable, String capability) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("schema_version", "eventium.error.v1");
        error.put("code", code);
        error.put("message", message);
        error.put("retryable", retryable);
        error.put("request_id", "11111111-2222-3333-4444-555555555555");
        error.put("details", Map.of());
        if (capability != null) {
            error.put("capability", capability);
        }
        return Json.write(Map.of("error", error));
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
