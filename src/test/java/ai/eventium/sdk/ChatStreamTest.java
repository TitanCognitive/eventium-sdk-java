package ai.eventium.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.eventium.sdk.ApiStatusException.AuthenticationException;
import ai.eventium.sdk.ApiStatusException.PermissionDeniedException;
import ai.eventium.sdk.EventiumException.ApiResponseException;
import ai.eventium.sdk.EventiumException.StreamException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** NDJSON chat streaming: parsing, termination, cancellation, resumption. */
class ChatStreamTest {

    private static final String REQUEST_ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee";

    private static String event(int sequence, String type, Map<String, Object> data) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("schema_version", "eventium.chat.event.v1");
        value.put("event_id", "evt-" + sequence);
        value.put("request_id", REQUEST_ID);
        value.put("sequence", sequence);
        value.put("type", type);
        value.put("data", data == null ? Map.of() : data);
        value.put("occurred_at", "2026-11-11T12:00:0" + Math.min(sequence, 9) + "Z");
        return Json.write(value);
    }

    private static String happyStream(boolean trailingNewline) {
        List<String> lines = List.of(
                event(1, "request.accepted", null),
                event(2, "atlas.evidence", Map.of("source", "doc-1", "score", 0.91d)),
                event(3, "response.delta", Map.of("delta", "Red ")),
                event(4, "response.delta", Map.of("delta", "is a colour.")),
                event(5, "done", Map.of("message_id", "m-1")));
        return String.join("\n", lines) + (trailingNewline ? "\n" : "");
    }

    private static MockGateway streaming(String body, int chunkSize) throws IOException {
        MockGateway gateway = new MockGateway();
        gateway.routeHandler("POST", Paths.CHAT_STREAM, (exchange, recorded) ->
                MockGateway.respondNdjson(exchange, body, chunkSize));
        return gateway;
    }

    @Test
    @DisplayName("yields events in order")
    void yieldsEventsInOrder() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi")) {
            List<String> types = new ArrayList<>();
            for (ChatEvent e : stream) {
                types.add(e.type().orElseThrow());
            }
            assertEquals(List.of("request.accepted", "atlas.evidence", "response.delta",
                    "response.delta", "done"), types);
            assertTrue(stream.completed());
            assertEquals("evt-5", stream.lastEventId().orElseThrow());
            assertEquals(REQUEST_ID, stream.requestId().orElseThrow());
        }
    }

    @Test
    @DisplayName("concatenates delta text and nothing else")
    void concatenatesText() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi")) {
            assertEquals("Red is a colour.", stream.text());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 7, 64})
    @DisplayName("handles a chunk boundary landing anywhere, including mid-object")
    void handlesChunkBoundaries(int chunkSize) throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), chunkSize);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi")) {
            assertEquals("Red is a colour.", stream.text());
        }
    }

    @Test
    @DisplayName("parses a final line with no trailing newline")
    void parsesFinalLineWithoutNewline() throws IOException {
        try (MockGateway gateway = streaming(happyStream(false), 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi")) {
            assertEquals(5, stream.collect().size());
        }
    }

    @Test
    @DisplayName("ignores blank lines")
    void ignoresBlankLines() throws IOException {
        try (MockGateway gateway = streaming("\n\n" + happyStream(true) + "\n\n", 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi")) {
            assertEquals(5, stream.collect().size());
        }
    }

    @Test
    @DisplayName("throws StreamException on an in-stream error event")
    void errorEventThrows() throws IOException {
        String body = event(1, "request.accepted", null) + "\n"
                + event(2, "error", Map.of(
                        "code", "ATLAS_UNAVAILABLE",
                        "message", "memory authority unreachable",
                        "retryable", true)) + "\n";
        try (MockGateway gateway = streaming(body, 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi")) {
            StreamException error = assertThrows(StreamException.class, stream::collect);
            assertEquals("ATLAS_UNAVAILABLE", error.code());
            assertEquals("memory authority unreachable", error.getMessage());
            assertTrue(error.retryable());
            assertEquals(REQUEST_ID, error.requestId());
        }
    }

    @Test
    @DisplayName("throws on a truncated stream rather than looking successful")
    void truncatedStreamThrows() throws IOException {
        // The HTTP status was 200. Without a terminal event the turn is
        // incomplete, and silence here is how a caller ships a half answer.
        String body = event(1, "request.accepted", null) + "\n"
                + event(2, "response.delta", Map.of("delta", "Red")) + "\n";
        try (MockGateway gateway = streaming(body, 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi")) {
            StreamException error = assertThrows(StreamException.class, stream::collect);
            assertEquals("STREAM_TRUNCATED", error.code());
            assertTrue(error.retryable());
            assertTrue(error.getMessage().contains("evt-2"));
        }
    }

    @Test
    @DisplayName("detects out-of-order sequences")
    void detectsOutOfOrder() throws IOException {
        String body = event(1, "request.accepted", null) + "\n"
                + event(1, "response.delta", Map.of("delta", "x")) + "\n";
        try (MockGateway gateway = streaming(body, 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi")) {
            StreamException error = assertThrows(StreamException.class, stream::collect);
            assertEquals("STREAM_OUT_OF_ORDER", error.code());
        }
    }

    @Test
    @DisplayName("a non-JSON line is a response validation error")
    void nonJsonLine() throws IOException {
        String body = event(1, "request.accepted", null) + "\nthis is not json\n";
        try (MockGateway gateway = streaming(body, 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi")) {
            assertThrows(ApiResponseException.class, stream::collect);
        }
    }

    @Test
    @DisplayName("an HTTP error is raised before any event is yielded")
    void httpErrorBeforeFirstEvent() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.CHAT_STREAM, 403,
                    MockGateway.canonicalError("ENTITLEMENT_REQUIRED", "no chat access", false));
            try (Eventium client = gateway.client()) {
                PermissionDeniedException error = assertThrows(
                        PermissionDeniedException.class, () -> client.chat().stream("hi"));
                assertEquals("ENTITLEMENT_REQUIRED", error.code());
            }
        }
    }

    @Test
    @DisplayName("a 401 is raised before the stream opens")
    void authErrorBeforeStream() throws IOException {
        try (MockGateway gateway = new MockGateway()) {
            gateway.route("POST", Paths.CHAT_STREAM, 401, MockGateway.LIVE_401_BAD_KEY);
            try (Eventium client = gateway.client()) {
                assertThrows(AuthenticationException.class, () -> client.chat().stream("hi"));
            }
        }
    }

    @Test
    @DisplayName("stopping early cancels and reports the stream incomplete")
    void stoppingEarlyCancels() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client()) {
            ChatStream stream = client.chat().stream("hi");
            try (ChatStream held = stream) {
                for (ChatEvent e : held) {
                    if ("response.delta".equals(e.type().orElse(""))) {
                        break;
                    }
                }
            }
            // False is the honest reading of a partial answer: it was not
            // finished, it was stopped.
            assertFalse(stream.completed());
            assertEquals("evt-3", stream.lastEventId().orElseThrow());
        }
    }

    @Test
    @DisplayName("sends Last-Event-ID when resuming")
    void resumeSendsHeader() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client();
                ChatStream stream =
                        client.chat().stream("hi", null, null, null, null, "evt-3")) {
            stream.collect();
            assertEquals("evt-3", gateway.last().header("Last-Event-ID"));
        }
    }

    @Test
    @DisplayName("accepts ndjson and sends the message")
    void requestShape() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi")) {
            stream.collect();
            assertEquals("application/x-ndjson", gateway.last().header("Accept"));
            assertEquals("hi", gateway.last().body().get("message"));
        }
    }

    @Test
    @DisplayName("refuses an empty message before sending anything")
    void refusesEmptyMessage() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client()) {
            assertThrows(IllegalArgumentException.class, () -> client.chat().stream("   "));
            assertEquals(0, gateway.totalRequests());
        }
    }

    @Test
    @DisplayName("refuses a non-UUID workspace id locally")
    void refusesBadWorkspaceId() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client()) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> client.chat().stream("hi", null, "not-a-uuid", null, null, null));
            assertTrue(error.getMessage().contains("workspaceId"));
            assertEquals(0, gateway.totalRequests());
        }
    }

    @Test
    @DisplayName("a stream can be iterated only once")
    void singlePass() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi")) {
            stream.collect();
            assertThrows(IllegalStateException.class, stream::iterator);
        }
    }

    @Test
    @DisplayName("close is idempotent")
    void closeIsIdempotent() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client()) {
            ChatStream stream = client.chat().stream("hi");
            stream.close();
            stream.close();
            assertFalse(stream.completed());
        }
    }

    @Test
    @DisplayName("an honest no-evidence answer is a normal event, not an error")
    void noEvidenceIsNotAnError() throws IOException {
        String body = event(1, "request.accepted", null) + "\n"
                + event(2, "atlas.no_evidence", Map.of()) + "\n"
                + event(3, "response.delta", Map.of("delta", "I do not know.")) + "\n"
                + event(4, "done", Map.of()) + "\n";
        try (MockGateway gateway = streaming(body, 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi")) {
            List<ChatEvent> events = stream.collect();
            assertTrue(events.stream()
                    .anyMatch(e -> "atlas.no_evidence".equals(e.type().orElse(""))));
            assertTrue(stream.completed());
        }
    }

    @Test
    @DisplayName("ChatEvent exposes the contract's event vocabulary")
    void eventVocabulary() {
        assertTrue(ChatEvent.TYPES.contains("approval.required"));
        assertEquals(14, ChatEvent.TYPES.size());
        assertEquals(3, ChatEvent.TERMINAL.size());
        ChatEvent delta = ChatEvent.from(
                Json.parseObject(event(1, "response.delta", Map.of("delta", "x"))));
        assertEquals("x", delta.text());
        assertFalse(delta.isTerminal());
        ChatEvent done = ChatEvent.from(Json.parseObject(event(2, "done", Map.of())));
        assertEquals("", done.text());
        assertTrue(done.isTerminal());
    }
}
