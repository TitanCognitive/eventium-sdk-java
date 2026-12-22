package ai.eventium.sdk;

import ai.eventium.sdk.Eventium.Request;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * The twelve published API families.
 *
 * <p>Each method maps to exactly one operation in the pinned contract, named
 * after what the operation does rather than after its HTTP verb, and matching
 * its counterpart in the Python and TypeScript SDKs. Families the contract does
 * not describe are <strong>absent</strong> rather than stubbed; the support
 * matrix records every one with the evidence for why.
 *
 * <p>Every operation has a blocking form and an {@code …Async} form returning a
 * {@link CompletableFuture}. Both go through the same request loop, so they
 * cannot disagree about retries, error translation or redirects.
 */
public final class Resources {

    private Resources() {
    }

    /** Shared plumbing: one client, and the two shapes every call takes. */
    abstract static class Base {
        final Eventium client;

        Base(Eventium client) {
            this.client = client;
        }

        <T> T one(Request spec, Function<Map<String, Object>, T> mapper) {
            return mapper.apply(client.requestObject(spec));
        }

        <T> CompletableFuture<T> oneAsync(
                Request spec, Function<Map<String, Object>, T> mapper) {
            return client.requestObjectAsync(spec).thenApply(mapper);
        }

        <T> List<T> many(Request spec, Function<Map<String, Object>, T> mapper) {
            return page(client.requestObject(spec), mapper);
        }

        <T> CompletableFuture<List<T>> manyAsync(
                Request spec, Function<Map<String, Object>, T> mapper) {
            return client.requestObjectAsync(spec).thenApply(body -> page(body, mapper));
        }

        /**
         * Read a page response's collection, whatever the gateway named it.
         *
         * <p>The contract describes these as "page" responses without naming
         * the collection key for every one of them, and the deployed gateway
         * is not uniform ({@code threads} here, {@code items} there). Trying
         * each known key is honest about that; picking one and getting it
         * wrong would return an empty list from a non-empty response.
         *
         * <p>New keys are APPENDED, never inserted: for a response carrying
         * two of them, precedence is observable behaviour, so inserting one
         * would silently change which collection an existing caller receives.
         *
         * <p>{@code keys} was missing until 2026-11-12 (SDK-DEFECT-01), which
         * is exactly the failure the paragraph above warns about:
         * {@code apiKeys().list()} returned an empty list from a good
         * response. The guard against a repeat is not vigilance but
         * {@code ContractCoverageTest.everyContractCollectionKeyIsRecognised},
         * which derives the required set from the pinned contract rather than
         * trusting this array to be complete.
         */
        @SuppressWarnings("unchecked")
        static <T> List<T> page(
                Map<String, Object> body, Function<Map<String, Object>, T> mapper) {
            String[] keys = {
                "items", "data", "results", "threads", "scopes", "tools",
                "skills", "endpoints", "deliveries", "events", "listings",
                "keys",
                // Appended for the 2026-12-09.3 re-pin (SDK-DEFECT-01): the
                // contract declares these array collections and page() must
                // find them or a 200 reads as []. api_key_scopes + models were
                // added by the 2026-11-20 developer operations; access_overlays
                // + privileged_grants by CapabilityDocumentV1
                // (GET /api/me/capabilities). Appended, never inserted.
                "api_key_scopes", "models", "access_overlays", "privileged_grants",
            };
            List<Object> raw = null;
            for (String key : keys) {
                Object value = body.get(key);
                if (value instanceof List) {
                    raw = (List<Object>) value;
                    break;
                }
            }
            if (raw == null) {
                return List.of();
            }
            List<T> out = new ArrayList<>(raw.size());
            for (Object item : raw) {
                if (item instanceof Map) {
                    out.add(mapper.apply((Map<String, Object>) item));
                }
            }
            return List.copyOf(out);
        }
    }

    // -- health ---------------------------------------------------------

    /** Gateway liveness. Both operations are unauthenticated. */
    public static final class Health extends Base {
        Health(Eventium client) {
            super(client);
        }

        /** {@code GET /api/health} — liveness and the deployed commit. */
        public ai.eventium.sdk.Health check() {
            return one(new Request("GET", Paths.HEALTH), ai.eventium.sdk.Health::from);
        }

        public CompletableFuture<ai.eventium.sdk.Health> checkAsync() {
            return oneAsync(new Request("GET", Paths.HEALTH), ai.eventium.sdk.Health::from);
        }

        /**
         * {@code GET /api/health/deps} — per-dependency health.
         *
         * <p>A dependency reported unhealthy here is why an otherwise valid
         * call may answer 503; check this before concluding a credential is at
         * fault. The contract describes an open object, so the decoded body is
         * returned unchanged.
         */
        public Map<String, Object> dependencies() {
            return client.requestObject(new Request("GET", Paths.HEALTH_DEPS));
        }

        public CompletableFuture<Map<String, Object>> dependenciesAsync() {
            return client.requestObjectAsync(new Request("GET", Paths.HEALTH_DEPS));
        }
    }

    // -- platform -------------------------------------------------------

    /** Unauthenticated service metadata. */
    public static final class Platform extends Base {
        Platform(Eventium client) {
            super(client);
        }

        /**
         * {@code GET /api/public-config} — feature flags and service URLs.
         *
         * <p>Includes {@code mcp_url}, the hosted MCP endpoint an MCP client
         * connects to. Reading it from here rather than hard-coding it means a
         * redeployment cannot leave an integration pointed at the wrong host.
         */
        public PublicConfig config() {
            return one(new Request("GET", Paths.PUBLIC_CONFIG), PublicConfig::from);
        }

        public CompletableFuture<PublicConfig> configAsync() {
            return oneAsync(new Request("GET", Paths.PUBLIC_CONFIG), PublicConfig::from);
        }
    }

    // -- me -------------------------------------------------------------

    /** The calling identity: what it can reach, and what it may do there. */
    public static final class Me extends Base {
        Me(Eventium client) {
            super(client);
        }

        /**
         * {@code GET /api/me/scopes} — the contexts this credential can address.
         *
         * <p>This is the SDK's project-discovery operation. Eventium's
         * published contract has no {@code /projects} collection; the
         * addressable workspace, project and channel contexts are what this
         * returns.
         */
        public List<Scope> scopes() {
            return many(new Request("GET", Paths.ME_SCOPES), Scope::from);
        }

        public CompletableFuture<List<Scope>> scopesAsync() {
            return manyAsync(new Request("GET", Paths.ME_SCOPES), Scope::from);
        }

        /**
         * {@code GET /api/me/capabilities} — one CapabilityDocumentV1.
         *
         * <p>Answers 404 for a scope the credential does not own, and 503 when
         * the entitlement authority is unreachable — it fails closed rather
         * than reporting an empty capability set, so do not read a 503 as "no
         * access".
         */
        public CapabilityDocument capabilities() {
            return capabilities(null);
        }

        public CapabilityDocument capabilities(String workspaceId) {
            return one(capabilitiesRequest(workspaceId), CapabilityDocument::from);
        }

        public CompletableFuture<CapabilityDocument> capabilitiesAsync(String workspaceId) {
            return oneAsync(capabilitiesRequest(workspaceId), CapabilityDocument::from);
        }

        private static Request capabilitiesRequest(String workspaceId) {
            Request spec = new Request("GET", Paths.ME_CAPABILITIES);
            if (workspaceId != null) {
                spec.query("workspace_id", Validate.text(workspaceId, "workspaceId"));
            }
            return spec;
        }
    }

    // -- api keys -------------------------------------------------------

    /** Manage the credentials this identity uses for server-to-server calls. */
    public static final class ApiKeys extends Base {
        ApiKeys(Eventium client) {
            super(client);
        }

        /** {@code GET /api/api-keys} — metadata for every key. No secrets. */
        public List<ApiKey> list() {
            return many(new Request("GET", Paths.API_KEYS), ApiKey::from);
        }

        public CompletableFuture<List<ApiKey>> listAsync() {
            return manyAsync(new Request("GET", Paths.API_KEYS), ApiKey::from);
        }

        /**
         * {@code POST /api/api-keys} — mint a key.
         *
         * <p>The secret is in the response and nowhere else; store it before
         * the object goes out of scope. {@link CreatedApiKey#toString()} masks
         * it, so logging the result does not write a live credential to disk.
         *
         * <p>Answers 403 when the plan does not permit another key.
         */
        public CreatedApiKey create(String name, List<String> scopes) {
            return one(createRequest(name, scopes), CreatedApiKey::from);
        }

        public CompletableFuture<CreatedApiKey> createAsync(String name, List<String> scopes) {
            return oneAsync(createRequest(name, scopes), CreatedApiKey::from);
        }

        private static Request createRequest(String name, List<String> scopes) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("name", Validate.text(name, "name"));
            List<String> resolved = Validate.strings(scopes, "scopes");
            if (!resolved.isEmpty()) {
                body.put("scopes", resolved);
            }
            return new Request("POST", Paths.API_KEYS).body(body);
        }

        /** {@code DELETE /api/api-keys/{key_id}} — revoke a key immediately. */
        public Map<String, Object> delete(String keyId) {
            return client.requestObject(deleteRequest(keyId));
        }

        public CompletableFuture<Map<String, Object>> deleteAsync(String keyId) {
            return client.requestObjectAsync(deleteRequest(keyId));
        }

        private static Request deleteRequest(String keyId) {
            return new Request("DELETE", Paths.fill(Paths.API_KEY_ITEM, "key_id", keyId));
        }
    }

    // -- webhooks -------------------------------------------------------

    /** Delivery destinations. */
    public static final class WebhookEndpoints extends Base {
        WebhookEndpoints(Eventium client) {
            super(client);
        }

        /** {@code GET /api/webhooks/endpoints} */
        public List<WebhookEndpoint> list() {
            return many(new Request("GET", Paths.WEBHOOK_ENDPOINTS), WebhookEndpoint::from);
        }

        public CompletableFuture<List<WebhookEndpoint>> listAsync() {
            return manyAsync(new Request("GET", Paths.WEBHOOK_ENDPOINTS), WebhookEndpoint::from);
        }

        /**
         * {@code POST /api/webhooks/endpoints} — register a destination.
         *
         * <p>Refuses a plaintext {@code http://} destination outside localhost:
         * a delivery carries tenant data and its signature, and posting that
         * unencrypted over the public internet discloses both.
         */
        public WebhookEndpoint create(String url, List<String> events, String description) {
            return one(createRequest(url, events, description), WebhookEndpoint::from);
        }

        public CompletableFuture<WebhookEndpoint> createAsync(
                String url, List<String> events, String description) {
            return oneAsync(createRequest(url, events, description), WebhookEndpoint::from);
        }

        private static Request createRequest(
                String url, List<String> events, String description) {
            String destination = Validate.text(url, "url");
            String lower = destination.toLowerCase(java.util.Locale.ROOT);
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
                throw new IllegalArgumentException(
                        "url must be an http(s) URL, received \"" + destination + "\"");
            }
            if (lower.startsWith("http://")) {
                String host = lower.substring("http://".length()).split("/")[0].split(":")[0];
                if (!EventiumOptions.LOCAL_HOSTS.contains(host)) {
                    throw new IllegalArgumentException(
                            "Refusing to register a plaintext http:// webhook destination ("
                                    + host + "): deliveries carry tenant data and a signature. "
                                    + "Use https://, or a localhost receiver for development.");
                }
            }
            List<String> selected = Validate.strings(events, "events");
            if (selected.isEmpty()) {
                throw new IllegalArgumentException(
                        "events must name at least one event type; list the available types "
                                + "with client.webhooks().eventTypes()");
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("url", destination);
            body.put("events", selected);
            if (description != null) {
                body.put("description", description);
            }
            return new Request("POST", Paths.WEBHOOK_ENDPOINTS).body(body);
        }

        /** {@code PATCH /api/webhooks/endpoints/{endpoint_id}} */
        public WebhookEndpoint update(
                String endpointId, String url, List<String> events, Boolean active) {
            return one(updateRequest(endpointId, url, events, active), WebhookEndpoint::from);
        }

        public CompletableFuture<WebhookEndpoint> updateAsync(
                String endpointId, String url, List<String> events, Boolean active) {
            return oneAsync(updateRequest(endpointId, url, events, active), WebhookEndpoint::from);
        }

        private static Request updateRequest(
                String endpointId, String url, List<String> events, Boolean active) {
            Map<String, Object> body = new LinkedHashMap<>();
            if (url != null) {
                body.put("url", Validate.text(url, "url"));
            }
            if (events != null) {
                body.put("events", Validate.strings(events, "events"));
            }
            if (active != null) {
                body.put("active", active);
            }
            if (body.isEmpty()) {
                // A PATCH with {} spends a request to change nothing, and is
                // almost always a caller passing an argument that was null by
                // accident.
                throw new IllegalArgumentException(
                        "Supply at least one of url, events or active to update an endpoint");
            }
            return new Request(
                    "PATCH", Paths.fill(Paths.WEBHOOK_ENDPOINT_ITEM, "endpoint_id", endpointId))
                    .body(body);
        }

        /**
         * {@code DELETE /api/webhooks/endpoints/{endpoint_id}}
         *
         * <p>{@code hard} requests permanent removal rather than deactivation.
         * It defaults to false because the soft form is reversible and the
         * contract offers no way back from the hard one.
         */
        public Map<String, Object> delete(String endpointId) {
            return delete(endpointId, false);
        }

        public Map<String, Object> delete(String endpointId, boolean hard) {
            return client.requestObject(deleteRequest(endpointId, hard));
        }

        public CompletableFuture<Map<String, Object>> deleteAsync(
                String endpointId, boolean hard) {
            return client.requestObjectAsync(deleteRequest(endpointId, hard));
        }

        private static Request deleteRequest(String endpointId, boolean hard) {
            Request spec = new Request(
                    "DELETE", Paths.fill(Paths.WEBHOOK_ENDPOINT_ITEM, "endpoint_id", endpointId));
            if (hard) {
                spec.query("hard", "true");
            }
            return spec;
        }
    }

    /** Event subscriptions, deliveries and the test emitter. */
    public static final class Webhooks extends Base {
        private final WebhookEndpoints endpoints;

        Webhooks(Eventium client) {
            super(client);
            this.endpoints = new WebhookEndpoints(client);
        }

        public WebhookEndpoints endpoints() {
            return endpoints;
        }

        /** {@code GET /api/webhooks/events} — the subscribable catalogue. */
        public List<WebhookEventType> eventTypes() {
            Map<String, Object> body = client.requestObject(
                    new Request("GET", Paths.WEBHOOK_EVENTS));
            List<WebhookEventType> out = new ArrayList<>();
            for (Object item : Json.array(body, "events")) {
                if (item instanceof String) {
                    // The catalogue has appeared as plain strings as well as
                    // objects; both are accepted rather than one guessed at.
                    out.add(WebhookEventType.from(Map.of("type", item)));
                } else if (item instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> cast = (Map<String, Object>) item;
                    out.add(WebhookEventType.from(cast));
                }
            }
            if (out.isEmpty()) {
                return Base.page(body, WebhookEventType::from);
            }
            return List.copyOf(out);
        }

        /**
         * {@code GET /api/webhooks/deliveries} — recent delivery attempts.
         *
         * <p>{@code limit} is the only paging control in the published
         * contract; there is no cursor, so this returns one page.
         */
        public List<WebhookDelivery> deliveries() {
            return deliveries(null);
        }

        public List<WebhookDelivery> deliveries(Integer limit) {
            return many(deliveriesRequest(limit), WebhookDelivery::from);
        }

        public CompletableFuture<List<WebhookDelivery>> deliveriesAsync(Integer limit) {
            return manyAsync(deliveriesRequest(limit), WebhookDelivery::from);
        }

        private static Request deliveriesRequest(Integer limit) {
            Request spec = new Request("GET", Paths.WEBHOOK_DELIVERIES);
            if (limit != null) {
                if (limit < 1) {
                    throw new IllegalArgumentException("limit must be >= 1");
                }
                spec.query("limit", limit);
            }
            return spec;
        }

        /**
         * {@code POST /api/webhooks/test} — queue a test delivery.
         *
         * <p>Use it to exercise a receiver's signature verification against a
         * real signed payload rather than a hand-built one.
         */
        public WebhookTestResult sendTest(
                String eventType, Map<String, Object> data, String endpointId) {
            return one(sendTestRequest(eventType, data, endpointId), WebhookTestResult::from);
        }

        public CompletableFuture<WebhookTestResult> sendTestAsync(
                String eventType, Map<String, Object> data, String endpointId) {
            return oneAsync(sendTestRequest(eventType, data, endpointId), WebhookTestResult::from);
        }

        private static Request sendTestRequest(
                String eventType, Map<String, Object> data, String endpointId) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("event_type",
                    Validate.text(eventType == null ? "webhook.test" : eventType, "eventType"));
            if (data != null) {
                body.put("data", new LinkedHashMap<>(data));
            }
            if (endpointId != null) {
                body.put("endpoint_id", Validate.text(endpointId, "endpointId"));
            }
            return new Request("POST", Paths.WEBHOOK_TEST).body(body);
        }
    }

    // -- chat -----------------------------------------------------------

    /** Conversation threads. */
    public static final class ChatThreads extends Base {
        ChatThreads(Eventium client) {
            super(client);
        }

        /** {@code GET /api/chat/threads} — threads owned by this identity. */
        public List<ChatThread> list() {
            return many(new Request("GET", Paths.CHAT_THREADS), ChatThread::from);
        }

        public CompletableFuture<List<ChatThread>> listAsync() {
            return manyAsync(new Request("GET", Paths.CHAT_THREADS), ChatThread::from);
        }

        /**
         * {@code POST /api/chat/threads} — create a thread (201).
         *
         * <p>{@code clientThreadId} is minted when null. The gateway stores it
         * as the thread's {@code source_id}, so re-sending the same value
         * returns the existing thread rather than creating a second one —
         * which is what makes a retried create safe.
         */
        public ChatThread create(
                String mode, String clientThreadId, String title) {
            return one(createRequest(mode, clientThreadId, title, null, null, null),
                    ChatThread::from);
        }

        public ChatThread create(
                String mode,
                String clientThreadId,
                String title,
                String workspaceId,
                String projectId,
                String channelId) {
            return one(
                    createRequest(mode, clientThreadId, title, workspaceId, projectId, channelId),
                    ChatThread::from);
        }

        public CompletableFuture<ChatThread> createAsync(
                String mode, String clientThreadId, String title) {
            return oneAsync(createRequest(mode, clientThreadId, title, null, null, null),
                    ChatThread::from);
        }

        static Request createRequest(
                String mode,
                String clientThreadId,
                String title,
                String workspaceId,
                String projectId,
                String channelId) {
            String resolvedMode = mode == null ? "single" : mode;
            if (!resolvedMode.equals("single") && !resolvedMode.equals("multi")) {
                throw new IllegalArgumentException(
                        "mode must be \"single\" or \"multi\", received \"" + resolvedMode + "\"");
            }
            Map<String, Object> body = new LinkedHashMap<>();
            // schema_version is pinned by the contract and is not a caller
            // argument: letting callers set it would let them send a version
            // this SDK has not been tested against.
            body.put("schema_version", "1.0");
            body.put("client_thread_id", Validate.uuid(
                    clientThreadId == null ? UUID.randomUUID().toString() : clientThreadId,
                    "clientThreadId"));
            body.put("mode", resolvedMode);
            if (title != null) {
                body.put("title", title);
            }
            if (workspaceId != null) {
                body.put("workspace_id", Validate.uuid(workspaceId, "workspaceId"));
            }
            if (projectId != null) {
                body.put("project_id", Validate.uuid(projectId, "projectId"));
            }
            if (channelId != null) {
                body.put("channel_id", Validate.uuid(channelId, "channelId"));
            }
            return new Request("POST", Paths.CHAT_THREADS).body(body);
        }
    }

    /** Atlas-backed chat: threads, and the streamed turn. */
    public static final class Chat extends Base {
        private final ChatThreads threads;

        /**
         * The {@code mode} enum of {@code POST /api/chat/stream}, which is a
         * DIFFERENT closed set from thread creation's. Conflating the two
         * sends {@code "single"} to an operation that accepts none of it.
         */
        private static final java.util.Set<String> STREAM_MODES =
                java.util.Set.of("auto", "write", "rule");

        Chat(Eventium client) {
            super(client);
            this.threads = new ChatThreads(client);
        }

        public ChatThreads threads() {
            return threads;
        }

        /**
         * {@code POST /api/chat/stream} — run a turn, streaming NDJSON events.
         *
         * <p>Returns a {@link ChatStream}. Use it in a try-with-resources block
         * so the connection is released even if you stop reading early, which
         * is also how a turn is cancelled from the client side.
         */
        public ChatStream stream(String message, String threadId) {
            return stream(message, threadId, "auto", null, null, null, null, null, null);
        }

        /**
         * {@code threadId} is REQUIRED and {@code mode} is the STREAM enum.
         *
         * <p>REWRITTEN 2026-12-11 because every earlier build of this method
         * produced a request the gateway rejects outright. It sent
         * {@code {"message": "<text>"}} plus an optional {@code thread_id};
         * walked against production, the gateway answers
         * {@code 422 "message must be an object."} and then names each further
         * missing field in turn. The required set is {@code schema_version},
         * {@code thread_id}, {@code client_request_id}, {@code message} as an
         * object whose {@code id} is a UUID, and {@code mode} -- at which point
         * the request passes validation and reaches the application.
         * {@code message.id} is required by the server and is NOT surfaced at
         * the top level of the published schema, so a reader of the contract
         * alone would not know to send it.
         *
         * <p>The single-argument {@code stream(message)} overload is gone: it
         * could not succeed, and it was the form our own README showed.
         *
         * <p>Re-send the SAME {@code clientRequestId} when resuming with
         * {@code lastEventId}. An unknown value on reconnect makes the server
         * dispatch a second execution instead of re-attaching to the first,
         * which is a silent duplicate run rather than a visible error.
         *
         * <p>{@code mode} is {@code auto}, {@code write} or {@code rule}. It is
         * a DIFFERENT closed set from thread creation's {@code single}/
         * {@code multi}; sending one to the other is a 422.
         */
        public ChatStream stream(
                String message,
                String threadId,
                String mode,
                String clientRequestId,
                String messageId,
                String workspaceId,
                String projectId,
                String channelId,
                String lastEventId) {
            String streamMode = mode == null ? "auto" : mode;
            if (!STREAM_MODES.contains(streamMode)) {
                throw new IllegalArgumentException(
                        "mode must be one of " + STREAM_MODES + ", received " + streamMode);
            }
            Map<String, Object> messageObject = new LinkedHashMap<>();
            messageObject.put(
                    "id",
                    messageId == null
                            ? java.util.UUID.randomUUID().toString()
                            : Validate.uuid(messageId, "messageId"));
            messageObject.put("content", Validate.text(message, "message"));

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("schema_version", "1.0");
            body.put("thread_id", Validate.uuid(threadId, "threadId"));
            body.put(
                    "client_request_id",
                    clientRequestId == null
                            ? java.util.UUID.randomUUID().toString()
                            : Validate.uuid(clientRequestId, "clientRequestId"));
            body.put("message", messageObject);
            body.put("mode", streamMode);
            if (workspaceId != null) {
                body.put("workspace_id", Validate.uuid(workspaceId, "workspaceId"));
            }
            if (projectId != null) {
                body.put("project_id", Validate.uuid(projectId, "projectId"));
            }
            if (channelId != null) {
                body.put("channel_id", Validate.uuid(channelId, "channelId"));
            }
            return client.streamNdjson(Paths.CHAT_STREAM, body, lastEventId, null);
        }
    }

    // -- mcp, skills, marketplace ---------------------------------------

    /** The hosted MCP tool catalogue, as the REST gateway exposes it. */
    public static final class McpTools extends Base {
        McpTools(Eventium client) {
            super(client);
        }

        /** {@code GET /api/mcp/tools} — tools available to this identity. */
        public List<McpTool> list() {
            return many(new Request("GET", Paths.MCP_TOOLS), McpTool::from);
        }

        public CompletableFuture<List<McpTool>> listAsync() {
            return manyAsync(new Request("GET", Paths.MCP_TOOLS), McpTool::from);
        }

        /** {@code POST /api/mcp/tools/install} */
        public Map<String, Object> install(String tool, String scope) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("tool", Validate.text(tool, "tool"));
            if (scope != null) {
                body.put("scope", Validate.text(scope, "scope"));
            }
            return client.requestObject(
                    new Request("POST", Paths.MCP_TOOLS_INSTALL).body(body));
        }

        /**
         * {@code POST /api/mcp/tools/invoke} — invoke a tool over REST.
         *
         * <p>This is the gateway's REST façade, not an MCP protocol session. To
         * speak MCP, point an MCP client at {@code mcp_url} from
         * {@link Platform#config()}.
         */
        public Map<String, Object> invoke(String tool, Map<String, Object> arguments) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("tool", Validate.text(tool, "tool"));
            if (arguments != null) {
                body.put("arguments", new LinkedHashMap<>(arguments));
            }
            return client.requestObject(
                    new Request("POST", Paths.MCP_TOOLS_INVOKE).body(body));
        }

        public CompletableFuture<Map<String, Object>> invokeAsync(
                String tool, Map<String, Object> arguments) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("tool", Validate.text(tool, "tool"));
            if (arguments != null) {
                body.put("arguments", new LinkedHashMap<>(arguments));
            }
            return client.requestObjectAsync(
                    new Request("POST", Paths.MCP_TOOLS_INVOKE).body(body));
        }
    }

    /** MCP namespace holder. */
    public static final class Mcp extends Base {
        private final McpTools tools;

        Mcp(Eventium client) {
            super(client);
            this.tools = new McpTools(client);
        }

        public McpTools tools() {
            return tools;
        }
    }

    /** Installable skills. */
    public static final class Skills extends Base {
        Skills(Eventium client) {
            super(client);
        }

        /**
         * {@code GET /api/skills}
         *
         * <p>The contract describes the response as an open object, so the
         * decoded body is returned unchanged rather than forced into a shape
         * this SDK would be guessing at.
         */
        public Map<String, Object> list() {
            return client.requestObject(new Request("GET", Paths.SKILLS));
        }

        /** {@code POST /api/skills/install} */
        public Map<String, Object> install(String skill, String scope) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("skill", Validate.text(skill, "skill"));
            if (scope != null) {
                body.put("scope", Validate.text(scope, "scope"));
            }
            return client.requestObject(new Request("POST", Paths.SKILLS_INSTALL).body(body));
        }
    }

    /** Exchange listings: discovery, publication and installation. */
    public static final class Marketplace extends Base {
        Marketplace(Eventium client) {
            super(client);
        }

        /** {@code GET /api/marketplace/listings} — visible versioned listings. */
        public List<MarketplaceListing> listListings() {
            return many(new Request("GET", Paths.MARKETPLACE_LISTINGS), MarketplaceListing::from);
        }

        public CompletableFuture<List<MarketplaceListing>> listListingsAsync() {
            return manyAsync(
                    new Request("GET", Paths.MARKETPLACE_LISTINGS), MarketplaceListing::from);
        }

        /**
         * {@code POST /api/marketplace/listings} — publish a listing (201).
         *
         * <p>The contract publishes no request schema, so the map is forwarded
         * unchanged. Field names come from the Exchange documentation, not from
         * this SDK.
         */
        public MarketplaceListing createListing(Map<String, Object> listing) {
            return one(new Request("POST", Paths.MARKETPLACE_LISTINGS)
                            .body(Validate.mapping(listing, "listing")),
                    MarketplaceListing::from);
        }

        /**
         * {@code POST /api/marketplace/listings/{listing_id}/install}
         *
         * <p>Answers 403 {@code SUBSCRIPTION_REQUIRED} while the commercial
         * gate is closed; that is an entitlement decision, not a client error.
         */
        public Map<String, Object> install(String listingId, Map<String, Object> options) {
            Request spec = new Request(
                    "POST", Paths.fill(Paths.MARKETPLACE_INSTALL, "listing_id", listingId));
            if (options != null && !options.isEmpty()) {
                spec.body(new LinkedHashMap<>(options));
            }
            return client.requestObject(spec);
        }
    }

    // -- documents, media, workspaces -----------------------------------

    /** Document intake into Atlas memory. */
    public static final class Documents extends Base {
        Documents(Eventium client) {
            super(client);
        }

        /**
         * {@code POST /api/documents/ingest} — queue intake (202).
         *
         * <p>Exactly one of {@code content} or {@code url}. A 202 means queued,
         * not ingested: poll the surface that owns the result rather than
         * assuming the document is retrievable when this returns.
         */
        public DocumentIngestReceipt ingest(
                String content, String url, String title, String workspaceId, String projectId) {
            return one(
                    ingestRequest(content, url, title, workspaceId, projectId),
                    DocumentIngestReceipt::from);
        }

        public DocumentIngestReceipt ingestContent(String content) {
            return ingest(content, null, null, null, null);
        }

        public DocumentIngestReceipt ingestUrl(String url) {
            return ingest(null, url, null, null, null);
        }

        public CompletableFuture<DocumentIngestReceipt> ingestAsync(
                String content, String url, String title, String workspaceId, String projectId) {
            return oneAsync(
                    ingestRequest(content, url, title, workspaceId, projectId),
                    DocumentIngestReceipt::from);
        }

        private static Request ingestRequest(
                String content, String url, String title, String workspaceId, String projectId) {
            boolean hasContent = content != null;
            boolean hasUrl = url != null;
            if (hasContent == hasUrl) {
                // Sending both leaves it to the server to pick, and which one
                // it picks is not in the contract.
                throw new IllegalArgumentException("Pass exactly one of content or url");
            }
            Map<String, Object> body = new LinkedHashMap<>();
            if (hasContent) {
                body.put("content", Validate.text(content, "content"));
            } else {
                body.put("url", Validate.text(url, "url"));
            }
            if (title != null) {
                body.put("title", title);
            }
            if (workspaceId != null) {
                body.put("workspace_id", Validate.uuid(workspaceId, "workspaceId"));
            }
            if (projectId != null) {
                body.put("project_id", Validate.uuid(projectId, "projectId"));
            }
            return new Request("POST", Paths.DOCUMENTS_INGEST).body(body);
        }
    }

    /** Media upload initiation. */
    public static final class Media extends Base {
        Media(Eventium client) {
            super(client);
        }

        /**
         * {@code POST /api/media/uploads/init} — begin an upload.
         *
         * <p>Returns the gateway's private media runtime DTO, forwarded
         * unchanged: the contract documents the response as an exact DTO
         * without a named schema, so typing it here would be inventing field
         * names.
         */
        public Map<String, Object> initUpload(Map<String, Object> descriptor) {
            return initUpload(descriptor, null);
        }

        public Map<String, Object> initUpload(
                Map<String, Object> descriptor, String idempotencyKey) {
            Request spec = new Request("POST", Paths.MEDIA_UPLOADS_INIT)
                    .body(Validate.mapping(descriptor, "descriptor"));
            if (idempotencyKey != null) {
                spec.idempotencyKey(idempotencyKey);
            }
            return client.requestObject(spec);
        }
    }

    /** Per-workspace agent and memory selection. */
    public static final class Workspaces extends Base {
        Workspaces(Eventium client) {
            super(client);
        }

        /** {@code POST /api/workspaces/{workspace_id}/agent-selection} */
        public Map<String, Object> selectAgent(
                String workspaceId, Map<String, Object> selection) {
            return client.requestObject(new Request(
                    "POST",
                    Paths.fill(Paths.WORKSPACE_AGENT_SELECTION, "workspace_id", workspaceId))
                    .body(Validate.mapping(selection, "selection")));
        }

        /**
         * {@code POST /api/workspaces/{workspace_id}/memory-selection}
         *
         * <p>Selects which Atlas memory the workspace reads and writes. It
         * changes which memory authority answers, and never bypasses Atlas.
         */
        public Map<String, Object> selectMemory(
                String workspaceId, Map<String, Object> selection) {
            return client.requestObject(new Request(
                    "POST",
                    Paths.fill(Paths.WORKSPACE_MEMORY_SELECTION, "workspace_id", workspaceId))
                    .body(Validate.mapping(selection, "selection")));
        }
    }
}
