package ai.eventium.sdk;

import ai.eventium.sdk.EventiumException.ApiConnectionException;
import ai.eventium.sdk.EventiumException.ApiResponseException;
import ai.eventium.sdk.EventiumException.ApiTimeoutException;
import ai.eventium.sdk.EventiumException.EventiumConfigException;
import ai.eventium.sdk.ApiStatusException.AuthenticationException;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * The official Eventium API client.
 *
 * <pre>{@code
 * try (Eventium client = Eventium.create()) {           // reads EVENTIUM_API_KEY
 *     for (Scope scope : client.me().scopes()) {
 *         System.out.println(scope.kind() + " " + scope.name());
 *     }
 * }
 * }</pre>
 *
 * <p>Every method maps to an operation in the <strong>published Eventium
 * developer contract</strong> at {@code https://api.eventium.ai/api/openapi.json}.
 * A pinned copy of the contract this release was built against ships inside
 * the jar; see {@link Contract}.
 *
 * <p>Operations the platform implements but does not publish are deliberately
 * absent. {@code sdk/python/docs/API-SUPPORT-MATRIX.md} governs all official
 * SDKs and records every API family with its status and the evidence behind
 * it.
 *
 * <p><strong>Blocking and asynchronous.</strong> Each operation has a
 * blocking form and an {@code …Async} form returning a
 * {@link CompletableFuture}; both go through the same request loop, so they
 * cannot disagree about retries, error translation or redirects.
 *
 * <p><strong>Thread safety.</strong> An instance is immutable after
 * construction and safe to share between threads. The underlying
 * {@link HttpClient} pools connections, so one client per application is the
 * intended shape — not one per request.
 *
 * <p><strong>Zero dependencies.</strong> Transport is the JDK's own
 * {@code java.net.http}, and JSON is handled internally, so this jar adds no
 * version constraint to a host application.
 */
public final class Eventium implements AutoCloseable {

    /** A hard ceiling on redirect hops, independent of the option. */
    private static final int MAX_REDIRECTS = 5;

    private final EventiumOptions options;
    private final HttpClient http;
    private final String userAgent;

    private final Resources.Health health;
    private final Resources.Platform platform;
    private final Resources.Me me;
    private final Resources.ApiKeys apiKeys;
    private final Resources.Webhooks webhooks;
    private final Resources.Chat chat;
    private final Resources.Mcp mcp;
    private final Resources.Skills skills;
    private final Resources.Marketplace marketplace;
    private final Resources.Documents documents;
    private final Resources.Media media;
    private final Resources.Workspaces workspaces;

    private Eventium(EventiumOptions options) {
        this.options = Objects.requireNonNull(options, "options");
        this.http = HttpClient.newBuilder()
                .connectTimeout(options.connectTimeout())
                // Redirects are handled in this class so a cross-origin hop
                // cannot carry the credential; the JDK must not follow them.
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.userAgent = "eventium-java/" + Version.VERSION
                + " (java " + System.getProperty("java.version") + ")";

        this.health = new Resources.Health(this);
        this.platform = new Resources.Platform(this);
        this.me = new Resources.Me(this);
        this.apiKeys = new Resources.ApiKeys(this);
        this.webhooks = new Resources.Webhooks(this);
        this.chat = new Resources.Chat(this);
        this.mcp = new Resources.Mcp(this);
        this.skills = new Resources.Skills(this);
        this.marketplace = new Resources.Marketplace(this);
        this.documents = new Resources.Documents(this);
        this.media = new Resources.Media(this);
        this.workspaces = new Resources.Workspaces(this);
    }

    /** A client configured from the environment. */
    public static Eventium create() {
        return new Eventium(EventiumOptions.builder().build());
    }

    public static Eventium create(EventiumOptions options) {
        return new Eventium(options);
    }

    /** A client with just an API key, otherwise default configuration. */
    public static Eventium withApiKey(String apiKey) {
        return new Eventium(EventiumOptions.builder().apiKey(apiKey).build());
    }

    // -- namespaces -----------------------------------------------------

    /** Gateway liveness. Both operations are unauthenticated. */
    public Resources.Health health() {
        return health;
    }

    /** Unauthenticated service metadata, including the hosted MCP endpoint. */
    public Resources.Platform platform() {
        return platform;
    }

    /** The calling identity: what it can reach, and what it may do there. */
    public Resources.Me me() {
        return me;
    }

    /** Manage the credentials this identity uses for server-to-server calls. */
    public Resources.ApiKeys apiKeys() {
        return apiKeys;
    }

    /** Event subscriptions, deliveries and the test emitter. */
    public Resources.Webhooks webhooks() {
        return webhooks;
    }

    /** Atlas-backed chat: threads, and the streamed turn. */
    public Resources.Chat chat() {
        return chat;
    }

    /** The hosted MCP tool catalogue, as the REST gateway exposes it. */
    public Resources.Mcp mcp() {
        return mcp;
    }

    /** Installable skills. */
    public Resources.Skills skills() {
        return skills;
    }

    /** Exchange listings: discovery, publication and installation. */
    public Resources.Marketplace marketplace() {
        return marketplace;
    }

    /** Document intake into Atlas memory. */
    public Resources.Documents documents() {
        return documents;
    }

    /** Media upload initiation. */
    public Resources.Media media() {
        return media;
    }

    /** Per-workspace agent and memory selection. */
    public Resources.Workspaces workspaces() {
        return workspaces;
    }

    // -- introspection --------------------------------------------------

    public String baseUrl() {
        return options.baseUrl();
    }

    public EventiumOptions options() {
        return options;
    }

    /** Whether a credential was configured. Not whether it is valid. */
    public boolean isAuthenticated() {
        return options.isAuthenticated();
    }

    /** Masks the credential, so logging a client cannot leak one. */
    @Override
    public String toString() {
        return "Eventium{baseUrl=" + options.baseUrl()
                + ", authenticated=" + options.isAuthenticated() + '}';
    }

    @Override
    public void close() {
        // HttpClient became AutoCloseable in 21; on 17 it has no close() and
        // its resources are reclaimed when it is unreachable. Reflection keeps
        // one artifact working on both without a multi-release jar.
        try {
            Object closeable = http;
            closeable.getClass().getMethod("close").invoke(closeable);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Java 17: nothing to do.
        }
    }

    // -- transport ------------------------------------------------------

    /** One request, described so the blocking and async paths share it. */
    static final class Request {
        String method = "GET";
        String path = "/";
        Map<String, String> query = new LinkedHashMap<>();
        Object body;
        Map<String, String> headers = new LinkedHashMap<>();
        String requestId;
        String idempotencyKey;
        Duration timeout;

        Request(String method, String path) {
            this.method = method;
            this.path = path;
        }

        Request query(String name, Object value) {
            if (value != null) {
                this.query.put(name, String.valueOf(value));
            }
            return this;
        }

        Request body(Object value) {
            this.body = value;
            return this;
        }

        Request idempotencyKey(String value) {
            this.idempotencyKey = value;
            return this;
        }

        Request requestId(String value) {
            this.requestId = value;
            return this;
        }
    }

    /** Send one request and return the decoded JSON object. */
    Map<String, Object> requestObject(Request spec) {
        String raw = requestText(spec);
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            return Json.parseObject(raw);
        } catch (Json.JsonException e) {
            throw new ApiResponseException(
                    spec.method + " " + spec.path + " returned a body this SDK cannot read "
                            + "as a JSON object: " + e.getMessage(),
                    truncate(raw));
        }
    }

    CompletableFuture<Map<String, Object>> requestObjectAsync(Request spec) {
        return requestTextAsync(spec).thenApply(raw -> {
            if (raw == null || raw.isBlank()) {
                return Map.of();
            }
            try {
                return Json.parseObject(raw);
            } catch (Json.JsonException e) {
                throw new ApiResponseException(
                        spec.method + " " + spec.path + " returned a body this SDK cannot "
                                + "read as a JSON object: " + e.getMessage(),
                        truncate(raw));
            }
        });
    }

    /** Send one request and return the raw body, applying retries. */
    String requestText(Request spec) {
        int attempt = 0;
        int hops = 0;
        URI uri = buildUri(spec.path, spec.query);
        while (true) {
            HttpRequest request = buildRequest(spec, uri, "application/json");
            Logging.request(spec.method, uri, headerMap(request), spec.body);
            HttpResponse<String> response;
            try {
                response = http.send(request, HttpResponse.BodyHandlers.ofString());
            } catch (HttpTimeoutException e) {
                if (attempt < options.retry().maxRetries()
                        && options.retry().shouldRetryConnection(spec.method, spec.idempotencyKey)) {
                    sleep(options.retry().backoff(attempt, null), spec, attempt, "timeout");
                    attempt++;
                    continue;
                }
                throw new ApiTimeoutException(
                        spec.method + " " + spec.path + " timed out", e);
            } catch (IOException e) {
                if (attempt < options.retry().maxRetries()
                        && options.retry().shouldRetryConnection(spec.method, spec.idempotencyKey)) {
                    sleep(options.retry().backoff(attempt, null), spec, attempt, "connection error");
                    attempt++;
                    continue;
                }
                throw new ApiConnectionException(
                        spec.method + " " + spec.path
                                + " failed before a response arrived: " + e.getMessage(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ApiConnectionException(
                        spec.method + " " + spec.path + " was interrupted", e);
            }

            Map<String, String> headers = collectHeaders(response);
            URI redirect = redirectTarget(response.statusCode(), headers, uri);
            if (redirect != null && hops < MAX_REDIRECTS) {
                hops++;
                uri = redirect;
                continue;
            }

            Logging.response(spec.method, spec.path, response.statusCode(),
                    headers.getOrDefault("x-request-id", "-"));

            if (response.statusCode() >= 300) {
                ApiStatusException error =
                        Errors.fromResponse(response.statusCode(), headers, response.body());
                if (attempt < options.retry().maxRetries()
                        && options.retry().shouldRetry(error, spec.method, spec.idempotencyKey)) {
                    Double after = error.retryAfterSeconds().orElse(null);
                    sleep(options.retry().backoff(attempt, after), spec, attempt, error.code());
                    attempt++;
                    continue;
                }
                throw error;
            }
            return response.body();
        }
    }

    CompletableFuture<String> requestTextAsync(Request spec) {
        // The async path reuses the blocking loop on the common ForkJoinPool
        // rather than duplicating the retry and redirect logic, which is the
        // one place the two could silently disagree. HttpClient's own async
        // API would require re-implementing both.
        return CompletableFuture.supplyAsync(() -> requestText(spec))
                .handle((value, failure) -> {
                    if (failure == null) {
                        return value;
                    }
                    Throwable cause =
                            failure instanceof CompletionException ? failure.getCause() : failure;
                    if (cause instanceof RuntimeException) {
                        throw (RuntimeException) cause;
                    }
                    throw new ApiConnectionException("asynchronous request failed", cause);
                });
    }

    /**
     * Open an {@code application/x-ndjson} stream.
     *
     * <p>The HTTP status is checked before the first event is yielded, so an
     * authentication or entitlement failure throws immediately rather than
     * appearing as an empty stream.
     */
    ChatStream streamNdjson(String path, Object body, String lastEventId, String requestId) {
        Request spec = new Request("POST", path).body(body).requestId(requestId);
        if (lastEventId != null && !lastEventId.isEmpty()) {
            spec.headers.put("Last-Event-ID", lastEventId);
        }
        spec.timeout = options.streamTimeout();
        URI uri = buildUri(path, spec.query);
        HttpRequest request = buildRequest(spec, uri, "application/x-ndjson");
        Logging.request("POST", uri, headerMap(request), body);

        HttpResponse<InputStream> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpTimeoutException e) {
            throw new ApiTimeoutException(
                    "POST " + path + " timed out before the stream opened", e);
        } catch (IOException e) {
            throw new ApiConnectionException(
                    "POST " + path + " failed before the stream opened: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiConnectionException("POST " + path + " was interrupted", e);
        }

        Map<String, String> headers = collectHeaders(response);
        if (response.statusCode() >= 300) {
            String raw = readAllQuietly(response.body());
            throw Errors.fromResponse(response.statusCode(), headers, raw);
        }
        return new ChatStream(response.body());
    }

    /**
     * Confirm the configured credential is accepted, cheaply.
     *
     * <p>Calls {@code GET /api/me/scopes} and returns {@code true} on success,
     * {@code false} on a 401. Every other failure is thrown, because "the
     * gateway is down" and "your key is wrong" are different answers, and
     * collapsing them into {@code false} is how a service ends up telling a
     * user to rotate a key that was fine.
     */
    public boolean verifyCredential() {
        if (!isAuthenticated()) {
            throw new EventiumConfigException(
                    "No credential configured: pass apiKey or set "
                            + EventiumOptions.ENV_API_KEY);
        }
        try {
            requestObject(new Request("GET", Paths.ME_SCOPES));
            return true;
        } catch (AuthenticationException e) {
            return false;
        }
    }

    // -- internals ------------------------------------------------------

    private URI buildUri(String path, Map<String, String> query) {
        StringBuilder url = new StringBuilder(options.baseUrl());
        url.append(path.startsWith("/") ? path : "/" + path);
        boolean first = true;
        for (Map.Entry<String, String> entry : query.entrySet()) {
            url.append(first ? '?' : '&');
            first = false;
            url.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
        }
        return URI.create(url.toString());
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private HttpRequest buildRequest(Request spec, URI uri, String accept) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(spec.timeout == null ? options.requestTimeout() : spec.timeout)
                .header("Accept", accept)
                .header("User-Agent", userAgent);

        for (Map.Entry<String, String> entry : options.defaultHeaders().entrySet()) {
            builder.header(entry.getKey(), entry.getValue());
        }
        if (options.apiKey() != null) {
            builder.header("X-Api-Key", options.apiKey());
        } else if (options.bearerToken() != null) {
            builder.header("Authorization", "Bearer " + options.bearerToken());
        }
        // The gateway requires Idempotency-Key on EVERY mutating operation, not
        // only on the five the published contract marks required. Measured
        // 2026-12-11: POST /api/chat/threads without it answers
        // 422 VALIDATION_FAILED, details.field = "Idempotency-Key", and the
        // server's own IdempotencyService.claim defaults to required=True at
        // roughly thirty call sites -- 21 of which compute their path at
        // runtime, so the surface cannot be enumerated from outside. Minting
        // here, where the credential header is already assembled, is what
        // makes the rule hold for operations nobody listed and for ones the
        // server adds later. Safe methods get none: nothing to deduplicate.
        //
        // spec.idempotencyKey stays the CALLER's value and is the ONLY thing
        // RetryPolicy sees -- see the note there. The two must not be merged.
        String wireIdempotencyKey = spec.idempotencyKey;
        if ((wireIdempotencyKey == null || wireIdempotencyKey.isEmpty())
                && !RetryPolicy.SAFE_METHODS.contains(
                        spec.method.toUpperCase(java.util.Locale.ROOT))) {
            wireIdempotencyKey = java.util.UUID.randomUUID().toString();
        }
        if (wireIdempotencyKey != null && !wireIdempotencyKey.isEmpty()) {
            builder.header("Idempotency-Key", wireIdempotencyKey);
        }
        if (spec.requestId != null && !spec.requestId.isEmpty()) {
            // The gateway echoes X-Request-ID into error envelopes, which is
            // how a caller correlates a failure with their own logs.
            builder.header("X-Request-ID", spec.requestId);
        }
        for (Map.Entry<String, String> entry : spec.headers.entrySet()) {
            builder.header(entry.getKey(), entry.getValue());
        }

        if (spec.body == null) {
            builder.method(spec.method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json");
            builder.method(
                    spec.method,
                    HttpRequest.BodyPublishers.ofString(Json.write(spec.body), StandardCharsets.UTF_8));
        }
        return builder.build();
    }

    private static Map<String, String> headerMap(HttpRequest request) {
        Map<String, String> out = new LinkedHashMap<>();
        request.headers().map().forEach((name, values) ->
                out.put(name, values.isEmpty() ? "" : values.get(0)));
        return out;
    }

    private static Map<String, String> collectHeaders(HttpResponse<?> response) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : response.headers().map().entrySet()) {
            List<String> values = entry.getValue();
            out.put(entry.getKey().toLowerCase(Locale.ROOT),
                    values.isEmpty() ? "" : values.get(0));
        }
        return out;
    }

    /**
     * Resolve a redirect this client is willing to follow, or {@code null}.
     *
     * <p>A cross-origin redirect is never followed with the credential
     * attached, because the destination is chosen by the response, not by the
     * caller — that is how an API key ends up in someone else's access log.
     */
    private URI redirectTarget(int status, Map<String, String> headers, URI from) {
        if (status < 300 || status >= 400 || !options.followRedirects()) {
            return null;
        }
        String location = headers.get("location");
        if (location == null || location.isBlank()) {
            return null;
        }
        URI target;
        try {
            target = from.resolve(location);
        } catch (IllegalArgumentException e) {
            return null;
        }
        boolean sameOrigin = Objects.equals(target.getScheme(), from.getScheme())
                && Objects.equals(target.getHost(), from.getHost())
                && target.getPort() == from.getPort();
        if (!sameOrigin) {
            Logging.warn("eventium refused a cross-origin redirect to "
                    + target.getHost() + " while holding a credential");
            return null;
        }
        return target;
    }

    private void sleep(Duration wait, Request spec, int attempt, String reason) {
        Logging.retry(spec.method, spec.path, attempt + 1, wait, reason);
        try {
            Thread.sleep(Math.max(0, wait.toMillis()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiConnectionException(
                    spec.method + " " + spec.path + " was interrupted while backing off", e);
        }
    }

    private static String readAllQuietly(InputStream stream) {
        try (InputStream in = stream) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static String truncate(String value) {
        return value.length() <= 500 ? value : value.substring(0, 500);
    }

    /** The pinned contract, for callers that want to inspect it. */
    public Optional<Map<String, Object>> contract() {
        return Optional.of(Contract.snapshot());
    }
}
