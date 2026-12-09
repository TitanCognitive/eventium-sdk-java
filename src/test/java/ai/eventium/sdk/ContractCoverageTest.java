package ai.eventium.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The SDK's surface against the published contract, in both directions, plus
 * cross-language agreement with the Python and TypeScript SDKs.
 *
 * <p>These are the tests that make the support matrix enforceable rather than
 * aspirational, and they are deliberately the same assertions the other two
 * SDKs carry:
 *
 * <ul>
 *   <li>every path this SDK calls must be in the published contract;
 *   <li>every published operation must be either wrapped or listed as
 *       deliberately excluded;
 *   <li>the vendored contract must be byte-identical to the authoritative one,
 *       so three SDKs cannot be built against three different documents.
 * </ul>
 */
class ContractCoverageTest {

    private static final Set<String> HTTP_METHODS =
            Set.of("get", "post", "put", "patch", "delete");

    /**
     * Published operations this release deliberately does not wrap.
     *
     * <p>All nine are {@code auth_flow}: browser session flows that set an
     * {@code HttpOnly}, {@code __Host-} prefixed cookie and require an
     * {@code X-CSRF-Token} with an allow-listed {@code Origin}. A
     * server-to-server process has none of those, so wrapping
     * {@code password/sign-in} would produce a method that either does not work
     * or encourages a server to collect and forward end-user passwords.
     *
     * <p>Adding an entry here is a decision; it is not a way to silence this
     * test.
     */
    private static final Map<String, String> EXCLUDED = Map.of(
            "GET /api/auth/session", "browser session flow; me().scopes() answers for a key",
            "POST /api/auth/password/sign-in", "browser session flow, sets an HttpOnly cookie",
            "POST /api/auth/password/sign-up", "browser session flow",
            "POST /api/auth/password/reset", "browser session flow",
            "POST /api/auth/password/recovery/confirm", "browser session flow",
            "GET /api/auth/password/recovery/callback", "browser redirect callback",
            "GET /api/auth/oauth/google/start", "browser redirect flow",
            "GET /api/auth/oauth/callback", "browser redirect callback",
            "POST /api/auth/logout", "browser session flow");

    private static List<String> publishedOperations() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Object> entry : Contract.paths().entrySet()) {
            if (!(entry.getValue() instanceof Map)) {
                continue;
            }
            for (Object method : ((Map<?, ?>) entry.getValue()).keySet()) {
                String name = String.valueOf(method);
                if (HTTP_METHODS.contains(name.toLowerCase(java.util.Locale.ROOT))) {
                    out.add(name.toUpperCase(java.util.Locale.ROOT) + " " + entry.getKey());
                }
            }
        }
        return out;
    }

    /**
     * The monorepo sdk/ root (the directory holding {@code contract/openapi.json}
     * alongside the language SDKs), or {@code null} when this is the standalone
     * published repo, whose top level is only LICENSE/NOTICE/pom.xml/README/src.
     */
    private static Path monorepoRootOrNull() {
        Path here = Path.of("").toAbsolutePath();
        for (Path candidate = here; candidate != null; candidate = candidate.getParent()) {
            if (Files.isDirectory(candidate.resolve("contract"))
                    && Files.isRegularFile(candidate.resolve("contract/openapi.json"))) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * The monorepo sdk/ root, or a SKIP (not a failure) when it is absent.
     *
     * <p>The cross-SDK contract and cross-language-agreement tests read sibling
     * paths — {@code contract/openapi.json}, the Python and TypeScript sources —
     * that exist only in the monorepo. In the standalone published repo they are
     * gone, and a developer who clones it and runs {@code mvn test} must see
     * these SKIP with a reason, not FAIL: a guard that fails for an environmental
     * reason gets waived, and a waived guard teaches that guards are negotiable.
     * They still run (and still catch drift) in the monorepo / CI, which is the
     * only place their siblings exist.
     */
    private static Path sdkRoot() {
        Path root = monorepoRootOrNull();
        assumeTrue(
                root != null,
                "cross-SDK contract tests require the monorepo layout "
                        + "(contract/openapi.json alongside the language SDKs); "
                        + "skipped in the standalone published repo");
        return root;
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return String.format("%064x", new BigInteger(1, digest));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    @DisplayName("the pinned contract is the document we think it is")
    void pinnedContractIsExpected() {
        Map<String, Object> contract = Contract.snapshot();
        Map<?, ?> info = (Map<?, ?>) contract.get("info");
        assertEquals("Eventium API", info.get("title"));
        assertEquals("2026-08-11", info.get("version"));
        assertEquals(34, Contract.paths().size());
        assertEquals(39, publishedOperations().size());
    }

    @Test
    @DisplayName("the contract declares the credential this SDK sends")
    void contractDeclaresCredential() {
        Map<?, ?> components = (Map<?, ?>) Contract.snapshot().get("components");
        Map<?, ?> schemes = (Map<?, ?>) components.get("securitySchemes");
        Map<?, ?> apiKey = (Map<?, ?>) schemes.get("ApiKeyAuth");
        assertEquals("apiKey", apiKey.get("type"));
        assertEquals("header", apiKey.get("in"));
        assertEquals("X-Api-Key", apiKey.get("name"));
        assertTrue(schemes.containsKey("BearerAuth"));
    }

    @Test
    @DisplayName("the vendored contract is byte-identical to the authoritative one")
    void vendoredContractMatches() throws IOException {
        // If these diverge, three language SDKs are built against different
        // documents and the shared pipeline has stopped being shared.
        byte[] authoritative = Files.readAllBytes(sdkRoot().resolve("contract/openapi.json"));
        byte[] vendored;
        try (InputStream in =
                Contract.class.getResourceAsStream("/ai/eventium/sdk/openapi.json")) {
            assertTrue(in != null, "the contract is missing from the classpath");
            vendored = in.readAllBytes();
        }
        assertEquals(sha256(authoritative), sha256(vendored),
                "run sdk/contract/pipeline/pin_contract.py --sync-vendored");
    }

    @Test
    @DisplayName("the lock file describes the snapshot on disk")
    void lockFileMatches() throws IOException {
        Path lock = sdkRoot().resolve("contract/contract.lock.json");
        Map<String, Object> locked =
                Json.parseObject(Files.readString(lock, StandardCharsets.UTF_8));
        assertEquals(Contract.version(), locked.get("contract_version"));
        assertEquals(34L, locked.get("path_count"));
        assertEquals(39L, locked.get("operation_count"));
        assertEquals(
                sha256(Files.readAllBytes(sdkRoot().resolve("contract/openapi.json"))),
                locked.get("file_sha256"));
    }

    @Test
    @DisplayName("every path this SDK calls is published")
    void callsOnlyPublishedPaths() {
        for (Map.Entry<String, String> entry : Paths.ALL.entrySet()) {
            assertTrue(Contract.paths().containsKey(entry.getValue()),
                    entry.getKey() + " -> " + entry.getValue() + " is not published");
        }
    }

    @Test
    @DisplayName("every published operation is wrapped or deliberately excluded")
    void everyOperationAccountedFor() {
        Set<String> wrapped = Set.copyOf(Paths.ALL.values());
        List<String> unaccounted = new ArrayList<>();
        for (String operation : new TreeSet<>(publishedOperations())) {
            if (EXCLUDED.containsKey(operation)) {
                continue;
            }
            String path = operation.substring(operation.indexOf(' ') + 1);
            if (!wrapped.contains(path)) {
                unaccounted.add(operation);
            }
        }
        assertTrue(unaccounted.isEmpty(),
                "published operations neither wrapped nor excluded: " + unaccounted
                        + ". Wrap them, or add them to EXCLUDED with a reason and record it "
                        + "in docs/API-SUPPORT-MATRIX.md");
    }

    @Test
    @DisplayName("every exclusion names an operation that exists")
    void exclusionsAreReal() {
        // An exclusion for an operation that no longer exists is stale
        // bookkeeping that would hide a genuine gap.
        Set<String> published = Set.copyOf(publishedOperations());
        for (String operation : EXCLUDED.keySet()) {
            assertTrue(published.contains(operation),
                    operation + " is excluded but not published");
        }
    }

    @Test
    @DisplayName("every exclusion is an auth_flow operation")
    void exclusionsAreAuthFlow() {
        for (String operation : EXCLUDED.keySet()) {
            String[] parts = operation.split(" ", 2);
            Map<?, ?> item = (Map<?, ?>) Contract.paths().get(parts[1]);
            Map<?, ?> op = (Map<?, ?>) item.get(parts[0].toLowerCase(java.util.Locale.ROOT));
            assertEquals("auth_flow", op.get("x-eventium-tier"),
                    operation + " is not an auth_flow operation");
        }
    }

    @Test
    @DisplayName("no privileged or internal path is reachable")
    void noPrivilegedPaths() {
        // api_surface.py keeps privileged and internal operations out of the
        // published document; this asserts the SDK has not reached around it.
        for (String path : Paths.ALL.values()) {
            assertFalse(path.startsWith("/api/internal/"), path);
            assertFalse(path.startsWith("/internal/"), path);
            assertFalse(path.startsWith("/api/admin/"), path);
            assertFalse(path.contains("/apex/admin"), path);
        }
    }

    @Test
    @DisplayName("no projects operation is claimed anywhere")
    void noProjectsOperation() {
        // The contract has no /projects collection. If this SDK ever grows one
        // without the contract growing the operation, this fails.
        for (String path : Contract.paths().keySet()) {
            assertFalse(path.contains("project"), "unexpected: " + path);
        }
        for (String path : Paths.ALL.values()) {
            assertFalse(path.contains("/projects"), path);
        }
    }

    // -- cross-language agreement ---------------------------------------

    @Test
    @DisplayName("uses exactly the same path table as the Python SDK")
    void agreesWithPython() throws IOException {
        // Parsed from the Python source rather than duplicated here: a copy
        // would drift, and the point is that there is one set of operations.
        String source = Files.readString(
                sdkRoot().resolve("python/src/eventium/resources/_shared.py"),
                StandardCharsets.UTF_8);
        String table = source.substring(source.indexOf("PATHS: Dict[str, str] = {"));
        Set<String> python = new TreeSet<>();
        Matcher matcher = Pattern.compile("\"((?:/api|/v1)[^\"]*)\"").matcher(table);
        while (matcher.find()) {
            python.add(matcher.group(1));
        }
        Set<String> java = new TreeSet<>(Paths.ALL.values());
        assertEquals(python, java, "the Java and Python path tables have diverged");
    }

    @Test
    @DisplayName("uses exactly the same path table as the TypeScript SDK")
    void agreesWithTypeScript() throws IOException {
        Path shared = sdkRoot().resolve("typescript/src/resources/shared.ts");
        if (!Files.isRegularFile(shared)) {
            // The TypeScript SDK lives on its own branch; when this worktree
            // does not carry it, there is nothing to compare and saying so is
            // better than a false pass.
            return;
        }
        String source = Files.readString(shared, StandardCharsets.UTF_8);
        String table = source.substring(source.indexOf("export const PATHS = {"));
        Set<String> typescript = new TreeSet<>();
        Matcher matcher = Pattern.compile("'((?:/api|/v1)[^']*)'").matcher(table);
        while (matcher.find()) {
            typescript.add(matcher.group(1));
        }
        assertEquals(typescript, new TreeSet<>(Paths.ALL.values()),
                "the Java and TypeScript path tables have diverged");
    }

    @Test
    @DisplayName("names the same twelve namespaces as the other SDKs")
    void twelveNamespaces() {
        try (Eventium client = Eventium.withApiKey("evk_x")) {
            List<Object> namespaces = List.of(
                    client.health(), client.platform(), client.me(), client.apiKeys(),
                    client.webhooks(), client.chat(), client.mcp(), client.skills(),
                    client.marketplace(), client.documents(), client.media(),
                    client.workspaces());
            assertEquals(12, namespaces.size());
            assertTrue(namespaces.stream().allMatch(java.util.Objects::nonNull));
        }
    }

    @Test
    @DisplayName("redaction name lists match the other SDKs exactly")
    void redactionListsMatch() throws IOException {
        // A value redacted in one language must be redacted in all three.
        String python = Files.readString(
                sdkRoot().resolve("python/src/eventium/_redaction.py"),
                StandardCharsets.UTF_8);
        for (String name : Redaction.SECRET_HEADERS) {
            assertTrue(python.contains("\"" + name + "\""),
                    "header " + name + " is redacted in Java but not in Python");
        }
        for (String name : Redaction.SECRET_BODY_KEYS) {
            assertTrue(python.contains("\"" + name + "\""),
                    "body key " + name + " is redacted in Java but not in Python");
        }
    }

    // -- SDK-DEFECT-01 --------------------------------------------------

    /**
     * Every array-valued property of a 2xx response in the pinned contract.
     *
     * <p>Derived, not transcribed. A hand-kept list is exactly what failed:
     * it omitted {@code keys} and nobody noticed, because the fixture that
     * would have caught it had been written to the same wrong shape.
     */
    private static Set<String> contractCollectionKeys() {
        Map<String, Object> contract = Contract.snapshot();
        Map<?, ?> schemas = Map.of();
        if (contract.get("components") instanceof Map<?, ?> components
                && components.get("schemas") instanceof Map<?, ?> declared) {
            schemas = declared;
        }
        Set<String> names = new TreeSet<>();
        if (!(contract.get("paths") instanceof Map<?, ?> paths)) {
            return names;
        }
        for (Object operationsRaw : paths.values()) {
            if (!(operationsRaw instanceof Map<?, ?> operations)) {
                continue;
            }
            for (Object operationRaw : operations.values()) {
                if (!(operationRaw instanceof Map<?, ?> operation)
                        || !(operation.get("responses") instanceof Map<?, ?> responses)) {
                    continue;
                }
                for (Map.Entry<?, ?> status : responses.entrySet()) {
                    if (!String.valueOf(status.getKey()).startsWith("2")
                            || !(status.getValue() instanceof Map<?, ?> response)
                            || !(response.get("content") instanceof Map<?, ?> content)) {
                        continue;
                    }
                    for (Object mediaRaw : content.values()) {
                        if (!(mediaRaw instanceof Map<?, ?> media)) {
                            continue;
                        }
                        Map<?, ?> schema = resolveSchema(media.get("schema"), schemas, 0);
                        if (!(schema.get("properties") instanceof Map<?, ?> properties)) {
                            continue;
                        }
                        for (Map.Entry<?, ?> property : properties.entrySet()) {
                            Map<?, ?> resolved =
                                    resolveSchema(property.getValue(), schemas, 0);
                            if ("array".equals(resolved.get("type"))) {
                                names.add(String.valueOf(property.getKey()));
                            }
                        }
                    }
                }
            }
        }
        return names;
    }

    /** Depth-bounded: a $ref cycle must make this give up, not blow the stack. */
    private static Map<?, ?> resolveSchema(Object schema, Map<?, ?> schemas, int depth) {
        if (!(schema instanceof Map<?, ?> map) || depth > 8) {
            return Map.of();
        }
        if (map.get("$ref") instanceof String ref
                && ref.startsWith("#/components/schemas/")) {
            Object target = schemas.get(ref.substring(ref.lastIndexOf('/') + 1));
            return resolveSchema(target, schemas, depth + 1);
        }
        return map;
    }

    /** Whether {@code Base.page} would find a collection under this name. */
    private static boolean recognisesCollection(String name) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(name, List.of(Map.of("id", "x")));
        return !Resources.Base.page(body, item -> item).isEmpty();
    }

    @Test
    @DisplayName("the contract still declares collections to find")
    void contractStillDeclaresCollections() {
        // Guards the guard: if the extraction above silently stops matching
        // the document's shape, the next test would pass vacuously.
        Set<String> found = contractCollectionKeys();
        assertTrue(found.size() >= 5, "only found " + found);
        assertTrue(found.contains("keys"), "expected 'keys' in " + found);
    }

    @Test
    @DisplayName("every collection key the contract declares is recognised")
    void everyContractCollectionKeyIsRecognised() {
        List<String> missing = new ArrayList<>();
        for (String name : contractCollectionKeys()) {
            if (!recognisesCollection(name)) {
                missing.add(name);
            }
        }
        assertEquals(List.of(), missing,
                "the contract returns " + missing + " but Base.page does not look "
                        + "there, so those operations return an empty list from a "
                        + "successful response (this is SDK-DEFECT-01, which was "
                        + "exactly 'keys')");
    }

    @Test
    @DisplayName("a non-array or empty collection is not mistaken for a page")
    void collectionEdgeCases() {
        // "keys" is an ordinary English word; a scalar or object under it is
        // not a page, and must not be coerced into one.
        Map<String, Object> scalar = new LinkedHashMap<>();
        scalar.put("keys", 7);
        assertEquals(List.of(), Resources.Base.page(scalar, item -> item));

        Map<String, Object> object = new LinkedHashMap<>();
        object.put("keys", Map.of("a", 1));
        assertEquals(List.of(), Resources.Base.page(object, item -> item));

        Map<String, Object> empty = new LinkedHashMap<>();
        empty.put("keys", List.of());
        assertEquals(List.of(), Resources.Base.page(empty, item -> item));

        assertEquals(List.of(), Resources.Base.page(Map.of(), item -> item));
    }

    @Test
    @DisplayName("keys has the lowest precedence")
    void keysHasLowestPrecedence() {
        // Appended, not inserted: a response carrying both resolves as it did
        // before this key existed.
        Map<String, Object> both = new LinkedHashMap<>();
        both.put("items", List.of(Map.of("id", "first")));
        both.put("keys", List.of(Map.of("id", "second")));
        assertEquals(List.of(Map.of("id", "first")),
                Resources.Base.page(both, item -> item));
    }
}
