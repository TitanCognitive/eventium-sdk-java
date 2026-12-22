# Eventium SDK for Java

The official Java client for the [Eventium API](https://api.eventium.ai).

```xml
<dependency>
  <groupId>ai.eventium</groupId>
  <artifactId>eventium-sdk</artifactId>
  <version>0.1.0</version>
</dependency>
```

```java
try (Eventium client = Eventium.create()) {          // reads EVENTIUM_API_KEY
    for (Scope scope : client.me().scopes()) {
        System.out.println(scope.kind() + " " + scope.id() + " " + scope.name());
    }
}
```

Java 17 or newer. **Zero runtime dependencies.**

---

## Two decisions worth knowing before you adopt it

**No HTTP library.** Transport is the JDK's own `java.net.http.HttpClient`,
final since Java 11, which already gives HTTP/2, TLS, timeouts, a
`CompletableFuture` API and streaming bodies. Adding OkHttp or Apache
HttpClient would hand every host application a version constraint it did not
ask for, and for what this contract needs it buys nothing.

**No JSON library either.** Jackson and Gson are two of the most common
sources of dependency conflict in a Java application, and an SDK is a library:
it does not get to choose the application's JSON stack. A small internal
reader and writer is used instead, with typed models written by hand on top of
it. It is bounded (nesting capped, non-finite numbers refused) and covered by
its own tests, because choosing not to depend on Jackson makes its correctness
this SDK's responsibility.

If that trade is wrong for you, the decoded `Map<String, Object>` is available
on every model through `raw()`, so you can hand it to whatever mapper you
already use.

## What this library covers

Every method maps to one operation in the **published Eventium developer
contract** — the document the gateway serves at
`https://api.eventium.ai/api/openapi.json`, generated from the running
service. This release implements all 39 published operations reachable with a
server-to-server credential, across the same twelve namespaces as the Python
and TypeScript SDKs.

Operations the platform implements but does not publish are **not** wrapped.
An undocumented route has no compatibility guarantee, and an SDK that called
one would break its users on a deployment they could not see.
`sdk/python/docs/API-SUPPORT-MATRIX.md` governs all official SDKs and records
every API family with its status and the evidence behind it.

| Namespace | Methods |
|---|---|
| `client.health()` | `check()`, `dependencies()` |
| `client.platform()` | `config()` |
| `client.me()` | `scopes()`, `capabilities()` |
| `client.apiKeys()` | `list()`, `create()`, `delete()` |
| `client.webhooks()` | `eventTypes()`, `deliveries()`, `sendTest()` |
| `client.webhooks().endpoints()` | `list()`, `create()`, `update()`, `delete()` |
| `client.chat()` | `stream()` |
| `client.chat().threads()` | `list()`, `create()` |
| `client.mcp().tools()` | `list()`, `install()`, `invoke()` |
| `client.skills()` | `list()`, `install()` |
| `client.marketplace()` | `listListings()`, `createListing()`, `install()` |
| `client.documents()` | `ingest()` |
| `client.media()` | `initUpload()` |
| `client.workspaces()` | `selectAgent()`, `selectMemory()` |

A test parses the Python SDK's path table out of its source and fails if the
two diverge, so the three clients cannot drift into calling different
operations.

## Blocking and asynchronous

Every operation has a blocking form and an `…Async` form returning a
`CompletableFuture`:

```java
CompletableFuture<List<Scope>> scopes = client.me().scopesAsync();
CompletableFuture<Health> health = client.health().checkAsync();
CompletableFuture.allOf(scopes, health).join();
```

Both go through the same request loop, so they cannot disagree about retries,
error translation or redirects. A failure arrives as the same typed exception,
wrapped in `ExecutionException` as the `CompletableFuture` contract requires.

## Authentication

| Credential | How to pass it | Use for |
|---|---|---|
| **API key** | `Eventium.withApiKey(…)` or `EVENTIUM_API_KEY` | Server-to-server. Sent as `X-Api-Key`. |
| **Bearer token** | `EventiumOptions.builder().bearerToken(…)` or `EVENTIUM_BEARER_TOKEN` | A caller that already holds a user session token. |

Pass one, never both — the gateway accepts one credential per request, and
sending two makes "which one authorised this call" unanswerable from the
client side, so the builder refuses it.

```java
try (Eventium client = Eventium.create()) {
    if (!client.verifyCredential()) {        // false means a genuine 401
        throw new IllegalStateException("key rejected");
    }
}
```

`verifyCredential()` returns `false` only for a real 401. Any other failure is
thrown, because "the gateway is down" and "your key is wrong" are different
answers, and collapsing them is how a service ends up telling a user to rotate
a key that was fine.

### Project and scope discovery

The published contract has **no `/projects` collection**. The addressable
contexts a credential may act in come from `client.me().scopes()`, and what it
may do in one from `client.me().capabilities(workspaceId)`:

```java
Scope workspace = client.me().scopes().stream()
        .filter(s -> "workspace".equals(s.kind()))
        .findFirst().orElseThrow();
CapabilityDocument caps = client.me().capabilities(workspace.id());
if (caps.allows("apex_workspace")) { … }
```

## Errors

Every failure is a typed, unchecked exception. Branch on `code()`, never on
`getMessage()`.

```java
try {
    client.documents().ingestContent("…");
} catch (AuthenticationException e) {
    // 401: credential missing or invalid
} catch (PermissionDeniedException e) {
    log.warn("{} {}", e.code(), e.capability());   // scope, membership or plan
} catch (RateLimitException e) {
    e.retryAfterSeconds().ifPresent(this::backOff);
} catch (ServiceUnavailableException e) {
    if (e.retryableStated() && !e.retryable()) {
        // A fail-closed gate, not an outage. Retrying will never help.
    }
} catch (ApiStatusException e) {
    log.error("{} {} {}", e.status(), e.code(), e.requestId());
}
```

`retryable()` is the server's own flag when the response carried the canonical
`eventium.error.v1` envelope, and this SDK's judgement from the status code
otherwise. `retryableStated()` tells you which you are reading — a distinction
that matters, because Eventium answers `503` for permanent fail-closed
dependency gates as well as for ordinary unavailability.

`requestId()` is what Eventium support needs to find your call.

The gateway actually speaks **three** error dialects: the documented envelope,
a flat `{"error": "Invalid API key"}` from the credential layer, and the
framework's own routing error. All three are normalised to the same fields.

## Timeouts and retries

```java
Eventium client = Eventium.create(EventiumOptions.builder()
        .connectTimeout(Duration.ofSeconds(5))
        .requestTimeout(Duration.ofSeconds(30))
        .streamTimeout(Duration.ofMinutes(10))
        .retry(RetryPolicy.of(4, Duration.ofMillis(500), Duration.ofSeconds(10)))
        .build());
```

Defaults: connect 10s, request 60s, stream 5min; two retries with exponential
backoff and full jitter, honouring `Retry-After` up to 30s.

A **non-idempotent** request is retried only when the server said
`retryable: true`, or when you passed an idempotency key. A `503` on a bare
`POST` is not replayed: it may already have been applied, and a silent
duplicate is worse than an error you can see.

## Streaming chat

`POST /api/chat/stream` answers NDJSON — one `eventium.chat.event.v1` object
per line — not Server-Sent Events.

```java
try (ChatStream stream = client.chat().stream("What is project Helios?")) {
    for (ChatEvent event : stream) {
        if ("atlas.evidence".equals(event.type().orElse(""))) {
            System.out.println("[evidence] " + event.data().get("source"));
        }
        System.out.print(event.text());
    }
    System.out.println("\ncomplete: " + stream.completed());
}
```

Leaving the block closes the connection, which is how a turn is cancelled from
the client side. An `error` event throws `StreamException`, and a stream that
ends without its terminal `done` event throws too — a 200 status is not
evidence that a turn finished. Pass `stream.lastEventId()` back to resume
rather than re-run.

## Logging and secrets

Nothing in this library logs a credential. Logging goes through
`java.util.logging` so the SDK adds no logging dependency — bridge it to
SLF4J or Log4j if that is what you use:

```java
Logger.getLogger("ai.eventium.sdk").setLevel(Level.FINE);
```

Request logging passes every header and body through an allow-list redactor,
and `toString()` on the client, its options and a created API key masks the
secret. Other defaults, each enforced rather than advised:

- a credential is never sent over plaintext `http://` to anything but
  localhost — the builder throws;
- redirects are not followed by default and **never** followed across origins
  while holding a credential;
- a credential passed through `header(…)` is refused;
- a plaintext `http://` webhook destination outside localhost is refused.

## ChatThread safety

An `Eventium` instance is immutable after construction and safe to share. The
underlying `HttpClient` pools connections, so **one client per application**
is the intended shape, not one per request.

A `ChatStream` reads a live socket: it is single-pass and not thread-safe.

## Contract pinning and drift

The contract this release was built against ships inside the jar:

```java
Contract.version();     // "2026-12-10.1"
Contract.paths().size() // 34
```

```bash
python ../contract/pipeline/check_drift.py   # 0 none, 1 additive, 2 breaking, 3 unreachable
```

That is the same shared pipeline the Python and TypeScript SDKs run, so the
three cannot disagree about whether the contract has moved.

## Development

```bash
mvn test                 # offline suite; no network
mvn test -Plive          # public live checks; authorised ones skip
mvn verify               # jar, sources, javadoc
```

## License

Apache-2.0, Copyright 2026 Titan Virtual Corp. See [LICENSE](LICENSE).

Report a problem, including a security issue, through
<https://www.eventium.ai/contact>. Include the SDK version, the contract
version and the `requestId()` from any error.
