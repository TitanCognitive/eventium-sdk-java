package ai.eventium.sdk;

import java.util.Map;

/**
 * Base class for every exception this library throws.
 *
 * <p>The hierarchy mirrors the Python and TypeScript SDKs so that a team using
 * more than one of them does not have to learn the failure model twice:
 *
 * <pre>
 * EventiumException
 * ├── EventiumConfigException        local misconfiguration, thrown before any call
 * ├── ApiConnectionException         no HTTP response was produced
 * │   └── ApiTimeoutException        a timeout elapsed
 * ├── ApiResponseException           a 2xx body could not be read as the contract describes
 * ├── StreamException                a stream failed after the status was already 200
 * └── ApiStatusException             a non-2xx response
 *     ├── BadRequestException            400
 *     ├── AuthenticationException        401
 *     ├── PermissionDeniedException      403
 *     ├── NotFoundException              404
 *     ├── ConflictException              409
 *     ├── UnprocessableEntityException   422
 *     ├── RateLimitException             429
 *     ├── UnexpectedRedirectException    3xx that was not followed
 *     └── ServerException                5xx
 *         └── ServiceUnavailableException    503
 * </pre>
 *
 * <p>All are unchecked. A checked exception on every call would force
 * {@code try}/{@code catch} around code that cannot do anything useful about a
 * 500, and the useful distinction here is which <em>kind</em> of failure it was
 * — which {@code instanceof} and {@link ApiStatusException#code()} answer.
 */
public class EventiumException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    EventiumException(String message) {
        super(message);
    }

    EventiumException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Thrown when the client was constructed with an unusable configuration.
     *
     * <p>Thrown before any network call, so it never consumes a retry budget.
     */
    public static class EventiumConfigException extends EventiumException {
        private static final long serialVersionUID = 1L;

        public EventiumConfigException(String message) {
            super(message);
        }
    }

    /** Thrown when the request never produced an HTTP response. */
    public static class ApiConnectionException extends EventiumException {
        private static final long serialVersionUID = 1L;

        public ApiConnectionException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Thrown when a connect, write or read timeout elapsed. */
    public static class ApiTimeoutException extends ApiConnectionException {
        private static final long serialVersionUID = 1L;

        public ApiTimeoutException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Thrown when a 2xx response could not be read as the contract describes. */
    public static class ApiResponseException extends EventiumException {
        private static final long serialVersionUID = 1L;

        private final transient String body;

        public ApiResponseException(String message, String body) {
            super(message);
            this.body = body;
        }

        /** The response body, truncated, or {@code null}. */
        public String body() {
            return body;
        }
    }

    /**
     * Thrown when a stream fails after the HTTP status was already 200.
     *
     * <p>A stream carrying a terminal {@code error} event, or ending without
     * the {@code done} event the contract requires, is a failure even though
     * the status line said success. A client that only checks the status
     * reports a failed turn as a success with no content.
     */
    public static class StreamException extends EventiumException {
        private static final long serialVersionUID = 1L;

        private final String code;
        private final String requestId;
        private final boolean retryable;
        private final transient Map<String, Object> details;

        public StreamException(
                String message,
                String code,
                String requestId,
                boolean retryable,
                Map<String, Object> details) {
            super(message);
            this.code = code == null ? "" : code;
            this.requestId = requestId == null ? "" : requestId;
            this.retryable = retryable;
            this.details = java.util.Collections.unmodifiableMap(
                    details == null ? new java.util.LinkedHashMap<>() : new java.util.LinkedHashMap<>(details));
        }

        /** The machine-readable code. Branch on this, never on the message. */
        public String code() {
            return code;
        }

        /** The gateway's request id, for correlating with Eventium's logs. */
        public String requestId() {
            return requestId;
        }

        /** Whether resuming or re-running is worth attempting. */
        public boolean retryable() {
            return retryable;
        }

        /** The failing event's {@code data} object. */
        public Map<String, Object> details() {
            return details;
        }
    }
}
