package ai.eventium.sdk;

import java.util.Map;
import java.util.Optional;

/**
 * Thrown for any non-2xx response.
 *
 * <p>{@link #retryable()} is the server's own flag when the response carried
 * the canonical {@code eventium.error.v1} envelope, and this SDK's judgement
 * from the status code otherwise. {@link #retryableStated()} says which of the
 * two you are reading — a distinction that matters, because Eventium answers
 * {@code 503} for permanent fail-closed dependency gates as well as for
 * ordinary unavailability, so a {@code 503} is not automatically transient and
 * a client that assumes it is will retry forever.
 *
 * <p>Branch on {@link #code()}, never on {@link #getMessage()}: prose changes
 * between releases and is not part of any contract.
 */
public class ApiStatusException extends EventiumException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;
    private final boolean retryable;
    private final boolean retryableStated;
    private final String requestId;
    private final String capability;
    private final transient Map<String, Object> details;
    private final transient Map<String, String> headers;
    private final transient String body;
    private final transient Double retryAfterSeconds;

    ApiStatusException(Builder builder) {
        super(builder.message);
        this.status = builder.status;
        this.code = builder.code == null || builder.code.isEmpty()
                ? "HTTP_" + builder.status
                : builder.code;
        this.retryable = builder.retryable;
        this.retryableStated = builder.retryableStated;
        this.requestId = builder.requestId == null ? "" : builder.requestId;
        this.capability = builder.capability == null ? "" : builder.capability;
        this.details = Json.immutable(builder.details);
        this.headers = builder.headers == null ? Map.of() : Map.copyOf(builder.headers);
        this.body = builder.body;
        this.retryAfterSeconds = builder.retryAfterSeconds;
    }

    /** The HTTP status code. */
    public int status() {
        return status;
    }

    /**
     * The machine-readable error code.
     *
     * <p>Falls back to a synthetic {@code HTTP_<status>} when the response did
     * not supply one — clearly synthetic, so it is never mistaken for a code
     * the server chose.
     */
    public String code() {
        return code;
    }

    /** Whether a replay is worth attempting. See the class note on 503. */
    public boolean retryable() {
        return retryable;
    }

    /** Whether the server stated retryability, or this SDK inferred it. */
    public boolean retryableStated() {
        return retryableStated;
    }

    /** The gateway's request id. This is what Eventium support needs. */
    public String requestId() {
        return requestId;
    }

    /**
     * The capability a {@code 403} named, or an empty string.
     *
     * <p>Present means "this credential's scope does not cover the operation";
     * absent on a {@code 403} usually means membership or a plan gate instead.
     */
    public String capability() {
        return capability;
    }

    /** The envelope's {@code details} object. */
    public Map<String, Object> details() {
        return details;
    }

    /** The response headers. The request credential is not among them. */
    public Map<String, String> headers() {
        return headers;
    }

    /** The raw response body, truncated. */
    public Optional<String> body() {
        return Optional.ofNullable(body);
    }

    /** The server's own {@code Retry-After}, in seconds, if it sent a usable one. */
    public Optional<Double> retryAfterSeconds() {
        return Optional.ofNullable(retryAfterSeconds);
    }

    @Override
    public String toString() {
        String text = "[" + status + " " + code + "] " + getMessage();
        return requestId.isEmpty() ? text : text + " (request_id=" + requestId + ")";
    }

    // -- subclasses -----------------------------------------------------

    /** 400 — the request itself is wrong. */
    public static final class BadRequestException extends ApiStatusException {
        private static final long serialVersionUID = 1L;

        BadRequestException(Builder b) {
            super(b);
        }
    }

    /** 401 — the credential is missing, malformed, expired or unknown. */
    public static final class AuthenticationException extends ApiStatusException {
        private static final long serialVersionUID = 1L;

        AuthenticationException(Builder b) {
            super(b);
        }
    }

    /**
     * 403 — the credential is valid but not entitled to this operation.
     *
     * <p>Covers a narrow key scope, a workspace or project the caller is not a
     * member of, and a plan-level entitlement gate. {@link #code()} and
     * {@link #capability()} distinguish them.
     */
    public static final class PermissionDeniedException extends ApiStatusException {
        private static final long serialVersionUID = 1L;

        PermissionDeniedException(Builder b) {
            super(b);
        }
    }

    /** 404 — no such resource, or none this credential may see. */
    public static final class NotFoundException extends ApiStatusException {
        private static final long serialVersionUID = 1L;

        NotFoundException(Builder b) {
            super(b);
        }
    }

    /** 409 — the request conflicts with current state. */
    public static final class ConflictException extends ApiStatusException {
        private static final long serialVersionUID = 1L;

        ConflictException(Builder b) {
            super(b);
        }
    }

    /** 422 — well formed but semantically rejected. */
    public static final class UnprocessableEntityException extends ApiStatusException {
        private static final long serialVersionUID = 1L;

        UnprocessableEntityException(Builder b) {
            super(b);
        }
    }

    /** 429 — {@link #retryAfterSeconds()} carries the server's own wait. */
    public static final class RateLimitException extends ApiStatusException {
        private static final long serialVersionUID = 1L;

        RateLimitException(Builder b) {
            super(b);
        }
    }

    /**
     * A 3xx this client did not follow.
     *
     * <p>A redirect is never data, so returning its empty body would surface
     * later as an unrelated parse failure. This names the {@code Location} the
     * gateway wanted instead.
     */
    public static final class UnexpectedRedirectException extends ApiStatusException {
        private static final long serialVersionUID = 1L;

        UnexpectedRedirectException(Builder b) {
            super(b);
        }
    }

    /** 5xx. */
    public static class ServerException extends ApiStatusException {
        private static final long serialVersionUID = 1L;

        ServerException(Builder b) {
            super(b);
        }
    }

    /**
     * 503 — the gateway is up but a dependency it needs is not.
     *
     * <p>Trust {@link #retryable()} when {@link #retryableStated()} is true.
     */
    public static final class ServiceUnavailableException extends ServerException {
        private static final long serialVersionUID = 1L;

        ServiceUnavailableException(Builder b) {
            super(b);
        }
    }

    // -- builder --------------------------------------------------------

    static final class Builder {
        String message = "";
        int status;
        String code;
        boolean retryable;
        boolean retryableStated;
        String requestId;
        String capability;
        Map<String, Object> details;
        Map<String, String> headers;
        String body;
        Double retryAfterSeconds;

        ApiStatusException build() {
            if (status >= 300 && status < 400) {
                return new UnexpectedRedirectException(this);
            }
            switch (status) {
                case 400:
                    return new BadRequestException(this);
                case 401:
                    return new AuthenticationException(this);
                case 403:
                    return new PermissionDeniedException(this);
                case 404:
                    return new NotFoundException(this);
                case 409:
                    return new ConflictException(this);
                case 422:
                    return new UnprocessableEntityException(this);
                case 429:
                    return new RateLimitException(this);
                case 503:
                    return new ServiceUnavailableException(this);
                default:
                    break;
            }
            if (status >= 500 && status < 600) {
                return new ServerException(this);
            }
            return new ApiStatusException(this);
        }
    }
}
