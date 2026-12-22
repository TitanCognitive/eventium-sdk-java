package ai.eventium.sdk;

import ai.eventium.sdk.EventiumException.ApiResponseException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * The pinned contract this release was built and tested against.
 *
 * <p>Shipped inside the jar so a client can state which contract it implements
 * without reaching the network, and so a drift check can compare the pinned
 * copy against the live one. The resource is byte-identical to
 * {@code sdk/contract/openapi.json}, and a test asserts that by digest.
 */
public final class Contract {

    private static final String RESOURCE = "/ai/eventium/sdk/openapi.json";

    private static volatile Map<String, Object> cached;

    private Contract() {
    }

    /** The pinned OpenAPI document, parsed once and cached. */
    public static Map<String, Object> snapshot() {
        Map<String, Object> local = cached;
        if (local != null) {
            return local;
        }
        synchronized (Contract.class) {
            if (cached == null) {
                cached = load();
            }
            return cached;
        }
    }

    /** The {@code info.version} of the pinned contract, e.g. {@code 2026-12-10.1}. */
    public static String version() {
        Object info = snapshot().get("info");
        if (info instanceof Map) {
            Object value = ((Map<?, ?>) info).get("version");
            return value == null ? "" : String.valueOf(value);
        }
        return "";
    }

    /** The paths the pinned contract publishes. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> paths() {
        Object paths = snapshot().get("paths");
        return paths instanceof Map ? (Map<String, Object>) paths : Map.of();
    }

    private static Map<String, Object> load() {
        try (InputStream in = Contract.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new ApiResponseException(
                        "the pinned contract is missing from the jar at " + RESOURCE
                                + "; the build did not include src/main/resources", null);
            }
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            // Unmodifiable, because this is shared state: a caller mutating it
            // would change what every other caller sees the contract to be.
            return Json.immutable(Json.parseObject(text));
        } catch (IOException e) {
            throw new ApiResponseException(
                    "could not read the pinned contract: " + e.getMessage(), null);
        }
    }
}
