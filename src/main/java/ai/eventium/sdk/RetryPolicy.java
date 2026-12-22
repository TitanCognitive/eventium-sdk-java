package ai.eventium.sdk;

import ai.eventium.sdk.EventiumException.EventiumConfigException;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Bounded retries with exponential backoff and full jitter.
 *
 * <p>Full jitter — {@code sleep = random() * ceiling} — rather than equal
 * jitter: with many clients retrying the same outage, the uniform draw is what
 * actually spreads the second wave out instead of merely blurring it.
 *
 * <p>The retry <em>decision</em> lives here too, in
 * {@link #shouldRetry(ApiStatusException, String, String)}, so the synchronous
 * and asynchronous paths cannot drift apart on the one rule that most needs to
 * be consistent.
 */
public final class RetryPolicy {

    /** Methods a replay cannot give a second effect. */
    static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    /** Statuses treated as transient when the server says nothing either way. */
    static final Set<Integer> RETRYABLE_STATUSES = Set.of(408, 425, 429, 500, 502, 503, 504);

    private final int maxRetries;
    private final Duration initialBackoff;
    private final Duration maxBackoff;
    private final Duration maxRetryAfter;

    private RetryPolicy(
            int maxRetries,
            Duration initialBackoff,
            Duration maxBackoff,
            Duration maxRetryAfter) {
        if (maxRetries < 0) {
            throw new EventiumConfigException("maxRetries must be >= 0");
        }
        if (initialBackoff.isZero() || initialBackoff.isNegative()
                || maxBackoff.isZero() || maxBackoff.isNegative()) {
            throw new EventiumConfigException("backoff values must be greater than zero");
        }
        this.maxRetries = maxRetries;
        this.initialBackoff = initialBackoff;
        this.maxBackoff = maxBackoff;
        this.maxRetryAfter = maxRetryAfter;
    }

    /** Two retries, 500 ms initial, 8 s ceiling, honouring Retry-After up to 30 s. */
    public static RetryPolicy defaults() {
        return new RetryPolicy(
                2, Duration.ofMillis(500), Duration.ofSeconds(8), Duration.ofSeconds(30));
    }

    public static RetryPolicy of(int maxRetries, Duration initialBackoff, Duration maxBackoff) {
        return new RetryPolicy(maxRetries, initialBackoff, maxBackoff, Duration.ofSeconds(30));
    }

    /** No retries at all. */
    public static RetryPolicy none() {
        return defaults().withMaxRetries(0);
    }

    public RetryPolicy withMaxRetries(int value) {
        return new RetryPolicy(value, initialBackoff, maxBackoff, maxRetryAfter);
    }

    public int maxRetries() {
        return maxRetries;
    }

    /**
     * How long to wait before the given zero-based retry index.
     *
     * @param attempt the retry index, 0 for the first retry
     * @param retryAfterSeconds the server's own {@code Retry-After}, or {@code null}
     */
    public Duration backoff(int attempt, Double retryAfterSeconds) {
        if (retryAfterSeconds != null) {
            Duration requested = Duration.ofMillis((long) (retryAfterSeconds * 1000));
            if (requested.compareTo(maxRetryAfter) <= 0) {
                return requested;
            }
            // Blocking the caller for ten minutes is not politeness.
        }
        long ceiling = Math.min(
                maxBackoff.toMillis(),
                initialBackoff.toMillis() * (1L << Math.min(attempt, 20)));
        long millis = (long) (ThreadLocalRandom.current().nextDouble() * ceiling);
        return Duration.ofMillis(millis);
    }

    /**
     * Whether a failed request may be sent again.
     *
     * <p>Three independent grounds, any one of which is enough:
     *
     * <ul>
     *   <li>the method is safe, so a replay cannot create a second effect;
     *   <li>the server set {@code retryable: true} in its own envelope — it is
     *       the only party that knows whether its handler had an effect before
     *       it failed;
     *   <li>the caller supplied an idempotency key, accepting that a replay is
     *       deduplicated server-side.
     * </ul>
     *
     * <p>Absent all three, a {@code 503} on a {@code POST} is <em>not</em>
     * retried: the request may well have been applied, and a silent duplicate
     * is worse than an error the caller can see.
     */
    /**
     * Whether a failed request may be sent again.
     *
     * <p>{@code idempotencyKey} is the CALLER's value and never the transport's
     * minted one, and that distinction is load-bearing rather than tidy. The
     * transport attaches a key to every unsafe request, because the gateway
     * requires the header far more widely than the published contract declares.
     * A predicate reading the wire value would make every POST retryable in one
     * step -- including the operations where nothing establishes that the server
     * has a claim to deduplicate against. A retry there is a second write, not a
     * replay. A caller who passes their own key has accepted that trade; a
     * minted key says only that the gateway demanded a header.
     */
    public boolean shouldRetry(ApiStatusException error, String method, String idempotencyKey) {
        if (!RETRYABLE_STATUSES.contains(error.status()) && !error.retryableStated()) {
            return false;
        }
        if (!error.retryable()) {
            return false;
        }
        if (SAFE_METHODS.contains(method.toUpperCase(java.util.Locale.ROOT))) {
            return true;
        }
        if (error.retryableStated()) {
            return true;
        }
        return idempotencyKey != null && !idempotencyKey.isEmpty();
    }

    /**
     * Whether a transport failure may be retried.
     *
     * <p>A connection failure or timeout does not say whether the server
     * received and acted on the request, so the same rule applies minus the
     * server's own statement, which by definition never arrived.
     */
    public boolean shouldRetryConnection(String method, String idempotencyKey) {
        return SAFE_METHODS.contains(method.toUpperCase(java.util.Locale.ROOT))
                || (idempotencyKey != null && !idempotencyKey.isEmpty());
    }

    @Override
    public String toString() {
        return "RetryPolicy{maxRetries=" + maxRetries
                + ", initialBackoff=" + initialBackoff
                + ", maxBackoff=" + maxBackoff
                + ", maxRetryAfter=" + maxRetryAfter
                + '}';
    }
}
