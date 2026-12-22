package ai.eventium.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The hand-written JSON reader and writer.
 *
 * <p>Tested thoroughly because it is the one component here that is reached
 * directly by network input, and because choosing not to depend on Jackson
 * means its correctness is this SDK's responsibility rather than someone
 * else's.
 */
class JsonTest {

    @Test
    @DisplayName("parses the shapes the contract actually uses")
    void parsesContractShapes() {
        Map<String, Object> value = Json.parseObject(
                "{\"a\":1,\"b\":\"two\",\"c\":true,\"d\":null,\"e\":[1,2],\"f\":{\"g\":1.5}}");
        assertEquals(1L, value.get("a"));
        assertEquals("two", value.get("b"));
        assertEquals(Boolean.TRUE, value.get("c"));
        assertNull(value.get("d"));
        assertEquals(List.of(1L, 2L), value.get("e"));
        assertEquals(1.5d, ((Map<?, ?>) value.get("f")).get("g"));
    }

    @Test
    @DisplayName("keeps an integral value integral")
    void integralStaysIntegral() {
        // A sequence number or an id coming back as 1.0 and printing as "1.0"
        // is the kind of detail that makes a client look broken.
        assertInstanceOf(Long.class, ((Map<?, ?>) Json.parse("{\"n\":7}")).get("n"));
        assertInstanceOf(Double.class, ((Map<?, ?>) Json.parse("{\"n\":7.0}")).get("n"));
    }

    @Test
    @DisplayName("handles every string escape the spec defines")
    void handlesEscapes() {
        Map<String, Object> value = Json.parseObject(
                "{\"s\":\"a\\\"b\\\\c\\/d\\be\\ff\\ng\\rh\\ti\\u0041j\"}");
        assertEquals("a\"b\\c/d\be\ff\ng\rh\ti" + "A" + "j", value.get("s"));
    }

    @Test
    @DisplayName("round-trips a value through write and parse")
    void roundTrips() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("text", "line\nbreak \"quoted\" \\slash");
        source.put("number", 42L);
        source.put("float", 1.25d);
        source.put("flag", false);
        source.put("nothing", null);
        source.put("list", List.of("a", "b"));
        source.put("nested", Map.of("k", "v"));

        Map<String, Object> parsed = Json.parseObject(Json.write(source));
        assertEquals(source.get("text"), parsed.get("text"));
        assertEquals(42L, parsed.get("number"));
        assertEquals(1.25d, parsed.get("float"));
        assertEquals(Boolean.FALSE, parsed.get("flag"));
        assertTrue(parsed.containsKey("nothing"));
        assertNull(parsed.get("nothing"));
    }

    @Test
    @DisplayName("escapes control characters when writing")
    void escapesControlCharacters() {
        // An unescaped control character makes a body the gateway cannot parse.
        String written = Json.write(Map.of("c", "a\u0001b"));
        assertTrue(written.contains("\\u0001"), written);
        assertEquals("a\u0001b", Json.parseObject(written).get("c"));
    }

    @Test
    @DisplayName("preserves insertion order")
    void preservesOrder() {
        // So a re-serialised body keeps the gateway's field order and a diff of
        // two payloads stays readable.
        Map<String, Object> value = Json.parseObject("{\"z\":1,\"a\":2,\"m\":3}");
        assertEquals(List.of("z", "a", "m"), List.copyOf(value.keySet()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "{",
        "}",
        "{\"a\"}",
        "{\"a\":}",
        "{\"a\":1,}",
        "[1,]",
        "{\"a\":1} trailing",
        "\"unterminated",
        "{\"a\":tru}",
        "{\"a\":\\u12}",
        "{\"a\":-}",
    })
    @DisplayName("rejects malformed input instead of guessing")
    void rejectsMalformed(String text) {
        assertThrows(Json.JsonException.class, () -> Json.parse(text));
    }

    @Test
    @DisplayName("bounds nesting rather than overflowing the stack")
    void boundsNesting() {
        // Without a cap this is a crash triggered by a response, which in a
        // server is a denial of service rather than a parse error.
        String deep = "[".repeat(Json.MAX_DEPTH + 5) + "]".repeat(Json.MAX_DEPTH + 5);
        Json.JsonException error =
                assertThrows(Json.JsonException.class, () -> Json.parse(deep));
        assertTrue(error.getMessage().contains("nesting"), error.getMessage());
    }

    @Test
    @DisplayName("rejects a non-object document where an object is required")
    void rejectsNonObject() {
        assertThrows(Json.JsonException.class, () -> Json.parseObject("[1,2]"));
        assertThrows(Json.JsonException.class, () -> Json.parseObject("\"text\""));
        assertThrows(Json.JsonException.class, () -> Json.parseObject("null"));
    }

    @Test
    @DisplayName("refuses to serialise a non-finite number")
    void refusesNonFinite() {
        // JSON has no NaN or Infinity, and emitting the token would produce a
        // body the gateway cannot parse.
        assertThrows(Json.JsonException.class, () -> Json.write(Map.of("n", Double.NaN)));
        assertThrows(
                Json.JsonException.class,
                () -> Json.write(Map.of("n", Double.POSITIVE_INFINITY)));
    }

    @Test
    @DisplayName("refuses to serialise a type it cannot represent")
    void refusesUnknownTypes() {
        Json.JsonException error = assertThrows(
                Json.JsonException.class, () -> Json.write(Map.of("o", new Object())));
        assertTrue(error.getMessage().contains("cannot serialise"), error.getMessage());
    }

    @Test
    @DisplayName("tolerates a null value where Map.copyOf would not")
    void immutableTolerantOfNulls() {
        // Map.copyOf throws on a null value, and "title": null is in the
        // thread schema. This was a real NPE before immutable() existed.
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("title", null);
        Map<String, Object> copy = Json.immutable(source);
        assertTrue(copy.containsKey("title"));
        assertNull(copy.get("title"));
        assertThrows(UnsupportedOperationException.class, () -> copy.put("x", 1));
    }

    @Test
    @DisplayName("typed accessors return null rather than throwing on a type mismatch")
    void typedAccessorsAreForgiving() {
        Map<String, Object> value = Json.parseObject(
                "{\"s\":1,\"b\":\"yes\",\"n\":\"ten\",\"o\":[],\"a\":{},\"xs\":[\"a\",1,\"b\"]}");
        assertNull(Json.string(value, "s"));
        assertNull(Json.bool(value, "b"));
        assertNull(Json.integer(value, "n"));
        assertTrue(Json.object(value, "o").isEmpty());
        assertTrue(Json.array(value, "a").isEmpty());
        // A mixed array yields only the strings, rather than failing the call.
        assertEquals(List.of("a", "b"), Json.strings(value, "xs"));
        assertNull(Json.string(value, "absent"));
    }

    @Test
    @DisplayName("reads an integral value through integer() even when it arrived as a double")
    void integerCoerces() {
        assertEquals(3L, Json.integer(Json.parseObject("{\"n\":3.0}"), "n"));
    }

    @Test
    @DisplayName("parses the pinned contract, which is the largest real document we have")
    void parsesThePinnedContract() {
        Map<String, Object> contract = Contract.snapshot();
        assertEquals("2026-12-10.1", Contract.version());
        assertEquals(37, Contract.paths().size());
        assertFalse(contract.isEmpty());
    }
}
