package ai.eventium.sdk;

import ai.eventium.sdk.EventiumException.ApiResponseException;
import ai.eventium.sdk.EventiumException.StreamException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * An NDJSON stream of chat events.
 *
 * <p>{@code POST /api/chat/stream} answers {@code application/x-ndjson}: one
 * {@code eventium.chat.event.v1} object per line, in {@code sequence} order,
 * ending with a {@code done} event. It is <strong>not</strong> Server-Sent
 * Events, so there is no {@code data:} prefix and no SSE framing — a client
 * written against SSE reads the whole body as one unparseable blob.
 *
 * <p>Two properties of this transport shape the design:
 *
 * <ul>
 *   <li>The HTTP status is 200 before the first event exists, so a failure
 *       arrives <em>inside</em> the stream as an {@code error} event. A client
 *       that only checks the status reports a failed turn as a success with no
 *       content.
 *   <li>The gateway accepts {@code Last-Event-ID}, so an interrupted stream
 *       can be resumed instead of re-running the whole turn.
 *       {@link #lastEventId()} is what you hand back.
 * </ul>
 *
 * <p>Use it in a try-with-resources block, so the connection is released even
 * when you stop reading early — which is also how a turn is cancelled from the
 * client side:
 *
 * <pre>{@code
 * try (ChatStream stream = client.chat().stream("What is project Helios?")) {
 *     for (ChatEvent event : stream) {
 *         System.out.print(event.text());
 *         if (enough) break;          // cancels; the body is closed on exit
 *     }
 *     System.out.println(stream.completed());
 * }
 * }</pre>
 *
 * <p>Not thread-safe, and single-pass: it reads a live socket, so it can be
 * iterated once.
 */
public final class ChatStream implements Iterable<ChatEvent>, AutoCloseable {

    private final BufferedReader reader;
    private boolean iterated;
    private boolean closed;

    private String lastEventId;
    private String requestId;
    private Long lastSequence;
    private boolean sawTerminal;
    private final boolean strictSequence;

    ChatStream(InputStream body) {
        this(body, true);
    }

    ChatStream(InputStream body, boolean strictSequence) {
        this.reader = new BufferedReader(
                new InputStreamReader(body, StandardCharsets.UTF_8));
        this.strictSequence = strictSequence;
    }

    /** The newest {@code event_id} seen; pass it back to resume. */
    public Optional<String> lastEventId() {
        return Optional.ofNullable(lastEventId);
    }

    /** The gateway's request id for this turn. */
    public Optional<String> requestId() {
        return Optional.ofNullable(requestId);
    }

    /**
     * Whether a terminal event was observed.
     *
     * <p>{@code false} after an early {@code break}, which is the honest
     * reading of a partial answer: it was not finished, it was stopped.
     */
    public boolean completed() {
        return sawTerminal;
    }

    @Override
    public Iterator<ChatEvent> iterator() {
        if (iterated) {
            throw new IllegalStateException(
                    "a ChatStream reads a live connection and can be iterated once");
        }
        iterated = true;
        return new EventIterator();
    }

    /** Consume the stream and return the concatenated assistant text. */
    public String text() {
        StringBuilder out = new StringBuilder();
        for (ChatEvent event : this) {
            out.append(event.text());
        }
        return out.toString();
    }

    /** Consume the stream and collect every event. */
    public List<ChatEvent> collect() {
        List<ChatEvent> out = new ArrayList<>();
        for (ChatEvent event : this) {
            out.add(event);
        }
        return List.copyOf(out);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            reader.close();
        } catch (IOException ignored) {
            // The body may already be closed or errored. Throwing here would
            // replace a real failure with a cleanup one.
        }
    }

    private final class EventIterator implements Iterator<ChatEvent> {

        private ChatEvent next;
        private boolean exhausted;

        @Override
        public boolean hasNext() {
            if (next != null) {
                return true;
            }
            if (exhausted) {
                return false;
            }
            next = readNext();
            if (next == null) {
                exhausted = true;
                // Only assert completeness once the stream has genuinely
                // ended: a caller who breaks out early never reaches here, so
                // an early exit is not reported as a truncated turn.
                assertComplete();
                return false;
            }
            return true;
        }

        @Override
        public ChatEvent next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            ChatEvent value = next;
            next = null;
            return value;
        }

        private ChatEvent readNext() {
            while (true) {
                String line;
                try {
                    line = reader.readLine();
                } catch (IOException e) {
                    throw new StreamException(
                            "chat stream failed while reading: " + e.getMessage(),
                            "STREAM_READ_FAILED",
                            requestId,
                            true,
                            Map.of());
                }
                if (line == null) {
                    return null;
                }
                String text = line.trim();
                if (text.isEmpty()) {
                    continue;
                }
                Map<String, Object> payload;
                try {
                    payload = Json.parseObject(text);
                } catch (Json.JsonException e) {
                    throw new ApiResponseException(
                            "chat stream produced a line that is not a JSON object: "
                                    + e.getMessage(),
                            text.length() > 500 ? text.substring(0, 500) : text);
                }
                ChatEvent event = ChatEvent.from(payload);
                observe(event);
                return event;
            }
        }
    }

    private void observe(ChatEvent event) {
        event.eventId().ifPresent(id -> lastEventId = id);
        if (requestId == null) {
            event.requestId().ifPresent(id -> requestId = id);
        }
        Long sequence = event.sequence().orElse(null);
        if (sequence != null) {
            if (strictSequence && lastSequence != null && sequence <= lastSequence) {
                throw new StreamException(
                        "chat stream events arrived out of order: sequence " + sequence
                                + " followed " + lastSequence,
                        "STREAM_OUT_OF_ORDER",
                        requestId,
                        false,
                        Map.of());
            }
            lastSequence = sequence;
        }
        if (event.isTerminal()) {
            sawTerminal = true;
        }
        if ("error".equals(event.type().orElse(""))) {
            Map<String, Object> data = event.data();
            String message = Json.string(data, "message");
            Boolean retryable = Json.bool(data, "retryable");
            throw new StreamException(
                    message == null ? "chat stream reported an error" : message,
                    Json.string(data, "code") == null ? "STREAM_ERROR" : Json.string(data, "code"),
                    event.requestId().orElse(requestId),
                    retryable != null && retryable,
                    data);
        }
    }

    private void assertComplete() {
        if (sawTerminal) {
            return;
        }
        throw new StreamException(
                "chat stream ended without a terminal event; the turn may be incomplete. "
                        + "Resume with lastEventId=" + lastEventId,
                "STREAM_TRUNCATED",
                requestId,
                true,
                Map.of());
    }
}
