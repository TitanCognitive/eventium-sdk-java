package ai.eventium.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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

    /**
     * Every streamed turn needs a thread. {@code threadId} became REQUIRED on
     * {@code chat().stream} in this release: the operation has no notion of a
     * turn without a thread, and the gateway refuses a request that omits it.
     * These tests used to call {@code stream("hi")} alone -- precisely the
     * call that could never have worked against the real service.
     */
    private static final String STREAM_THREAD_ID = "7f3b9c21-5d64-4e1a-9b02-0c8e4a1d6f35";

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
                ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID)) {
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
                ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID)) {
            assertEquals("Red is a colour.", stream.text());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 7, 64})
    @DisplayName("handles a chunk boundary landing anywhere, including mid-object")
    void handlesChunkBoundaries(int chunkSize) throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), chunkSize);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID)) {
            assertEquals("Red is a colour.", stream.text());
        }
    }

    @Test
    @DisplayName("parses a final line with no trailing newline")
    void parsesFinalLineWithoutNewline() throws IOException {
        try (MockGateway gateway = streaming(happyStream(false), 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID)) {
            assertEquals(5, stream.collect().size());
        }
    }

    @Test
    @DisplayName("ignores blank lines")
    void ignoresBlankLines() throws IOException {
        try (MockGateway gateway = streaming("\n\n" + happyStream(true) + "\n\n", 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID)) {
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
                ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID)) {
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
                ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID)) {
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
                ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID)) {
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
                ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID)) {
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
                        PermissionDeniedException.class, () -> client.chat().stream("hi", STREAM_THREAD_ID));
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
                assertThrows(AuthenticationException.class, () -> client.chat().stream("hi", STREAM_THREAD_ID));
            }
        }
    }

    @Test
    @DisplayName("stopping early cancels and reports the stream incomplete")
    void stoppingEarlyCancels() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client()) {
            ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID);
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
                        client.chat().stream(
                                "hi", STREAM_THREAD_ID, null, null, null, null, null, null,
                                "evt-3")) {
            stream.collect();
            assertEquals("evt-3", gateway.last().header("Last-Event-ID"));
        }
    }

    @Test
    @DisplayName("sends every field POST /api/chat/stream requires")
    void requestShape() throws IOException {
        // The BODY is the subject here, not the parsing. Walked against
        // production 2026-12-11: the gateway names one missing field per 422
        // and the sequence ends at schema_version, thread_id,
        // client_request_id, message as an OBJECT with a UUID id, and mode.
        // This test asserted only that message == "hi", which is exactly the
        // shape the gateway refuses with "message must be an object."
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID)) {
            stream.collect();
            Map<String, Object> body = gateway.last().body();
            assertEquals("application/x-ndjson", gateway.last().header("Accept"));
            assertEquals("1.0", body.get("schema_version"));
            assertEquals(STREAM_THREAD_ID, body.get("thread_id"));
            assertEquals("auto", body.get("mode"));
            java.util.UUID.fromString((String) body.get("client_request_id"));

            Object message = body.get("message");
            assertTrue(message instanceof Map, "message must be an object, not a string");
            @SuppressWarnings("unchecked")
            Map<String, Object> messageObject = (Map<String, Object>) message;
            java.util.UUID.fromString((String) messageObject.get("id"));
            assertEquals("hi", messageObject.get("content"));

            // The header the gateway enforces, which no SDK sent before this.
            String key = gateway.last().header("Idempotency-Key");
            assertNotNull(key, "no Idempotency-Key was sent on a POST");
            assertFalse(key.isEmpty(), "the minted key was empty");
        }
    }

    @Test
    @DisplayName("refuses the thread mode enum on the stream operation")
    void streamModeIsItsOwnEnum() throws IOException {
        // "single"/"multi" belong to thread creation. Two closed enums on two
        // operations in one namespace is a standing invitation to send one to
        // the other, and the gateway would answer 422.
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client()) {
            IllegalArgumentException error = assertThrows(
                    IllegalArgumentException.class,
                    () -> client.chat().stream(
                            "hi", STREAM_THREAD_ID, "single", null, null, null, null, null, null));
            assertTrue(error.getMessage().contains("mode must be one of"), error.getMessage());
            assertEquals(0, gateway.totalRequests());
        }
    }

    @Test
    @DisplayName("sends a caller-supplied client_request_id unchanged")
    void callerRequestIdIsPreserved() throws IOException {
        // Resuming requires re-sending the SAME value: an unknown
        // client_request_id on reconnect makes the server dispatch a second
        // execution rather than re-attaching, a silent duplicate run.
        String mine = "9c0f1e2d-3a4b-4c5d-8e9f-0a1b2c3d4e5f";
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream(
                        "hi", STREAM_THREAD_ID, "auto", mine, null, null, null, null, null)) {
            stream.collect();
            assertEquals(mine, gateway.last().body().get("client_request_id"));
        }
    }

    @Test
    @DisplayName("refuses an empty message before sending anything")
    void refusesEmptyMessage() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client()) {
            assertThrows(IllegalArgumentException.class, () -> client.chat().stream("   ", STREAM_THREAD_ID));
            assertEquals(0, gateway.totalRequests());
        }
    }

    @Test
    @DisplayName("refuses a non-UUID workspace id locally")
    void refusesBadWorkspaceId() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client()) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> client.chat().stream(
                            "hi", STREAM_THREAD_ID, null, null, null, "not-a-uuid", null,
                            null, null));
            assertTrue(error.getMessage().contains("workspaceId"));
            assertEquals(0, gateway.totalRequests());
        }
    }

    @Test
    @DisplayName("a stream can be iterated only once")
    void singlePass() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client();
                ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID)) {
            stream.collect();
            assertThrows(IllegalStateException.class, stream::iterator);
        }
    }

    @Test
    @DisplayName("close is idempotent")
    void closeIsIdempotent() throws IOException {
        try (MockGateway gateway = streaming(happyStream(true), 0);
                Eventium client = gateway.client()) {
            ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID);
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
                ChatStream stream = client.chat().stream("hi", STREAM_THREAD_ID)) {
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
