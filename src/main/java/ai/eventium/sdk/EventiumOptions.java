package ai.eventium.sdk;

import ai.eventium.sdk.EventiumException.EventiumConfigException;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Resolved client configuration.
 *
 * <p>Built with {@link #builder()}. Explicit values win over environment
 * variables, so a process that exports {@code EVENTIUM_API_KEY} for one
 * purpose can still construct a client for another credential without
 * unsetting it.
 *
 * <p>Every validation here happens at construction, before any network call,
 * so a misconfiguration never consumes a retry budget or produces a confusing
 * 401.
 */
public final class EventiumOptions {

    /** The production gateway. */
    public static final String DEFAULT_BASE_URL = "https://api.eventium.ai";

    public static final String ENV_API_KEY = "EVENTIUM_API_KEY";
    public static final String ENV_BEARER_TOKEN = "EVENTIUM_BEARER_TOKEN";
    public static final String ENV_BASE_URL = "EVENTIUM_BASE_URL";

    /**
     * Hosts for which a plaintext {@code http://} base URL is accepted.
     *
     * <p>Anywhere else, sending a credential without TLS is refused rather
     * than warned about.
     */
    static final Set<String> LOCAL_HOSTS =
            Set.of("localhost", "127.0.0.1", "::1", "[::1]", "0.0.0.0");

    private final String baseUrl;
    private final String apiKey;
    private final String bearerToken;
    private final Duration connectTimeout;
    private final Duration requestTimeout;
    private final Duration streamTimeout;
    private final RetryPolicy retry;
    private final Map<String, String> defaultHeaders;
    private final boolean followRedirects;

    private EventiumOptions(Builder builder) {
        Function<String, String> env =
                builder.env == null ? System::getenv : builder.env;

        String key = clean(builder.apiKey);
        if (key == null) {
            key = clean(env.apply(ENV_API_KEY));
        }
        String bearer = clean(builder.bearerToken);
        if (bearer == null) {
            bearer = clean(env.apply(ENV_BEARER_TOKEN));
        }
        if (key != null && bearer != null) {
            throw new EventiumConfigException(
                    "Pass either apiKey or bearerToken, not both: the gateway accepts "
                            + "one credential per request, and sending two makes which one "
                            + "authorised the call unanswerable from the client side.");
        }
        this.apiKey = key;
        this.bearerToken = bearer;

        String url = clean(builder.baseUrl);
        if (url == null) {
            url = clean(env.apply(ENV_BASE_URL));
        }
        if (url == null) {
            url = DEFAULT_BASE_URL;
        }
        this.baseUrl = normaliseBaseUrl(url);
        assertTransportIsSafe(this.baseUrl, key != null || bearer != null);

        this.connectTimeout = requirePositive(builder.connectTimeout, "connectTimeout");
        this.requestTimeout = requirePositive(builder.requestTimeout, "requestTimeout");
        this.streamTimeout = requirePositive(builder.streamTimeout, "streamTimeout");
        this.retry = builder.retry == null ? RetryPolicy.defaults() : builder.retry;
        this.followRedirects = builder.followRedirects;

        Map<String, String> headers = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : builder.defaultHeaders.entrySet()) {
            String name = entry.getKey() == null ? "" : entry.getKey();
            String lowered = name.toLowerCase(Locale.ROOT);
            if (lowered.equals("x-api-key") || lowered.equals("authorization")) {
                throw new EventiumConfigException(
                        "Set the credential with apiKey or bearerToken, not through "
                                + "defaultHeaders: a credential passed as a header bypasses "
                                + "redaction and the transport-safety check.");
            }
            if (entry.getValue() == null) {
                // Map.copyOf below would NPE, and a null header value is
                // almost always a caller reading an unset config value.
                throw new EventiumConfigException(
                        "defaultHeaders[\"" + name + "\"] is null; omit the header instead");
            }
            headers.put(name, entry.getValue());
        }
        this.defaultHeaders = Map.copyOf(headers);
    }

    public static Builder builder() {
        return new Builder();
    }

    public String baseUrl() {
        return baseUrl;
    }

    /** The configured API key, or {@code null}. Never logged; see {@link #toString()}. */
    String apiKey() {
        return apiKey;
    }

    String bearerToken() {
        return bearerToken;
    }

    public Duration connectTimeout() {
        return connectTimeout;
    }

    public Duration requestTimeout() {
        return requestTimeout;
    }

    /** A stream may legitimately stay open for minutes; this is its own budget. */
    public Duration streamTimeout() {
        return streamTimeout;
    }

    public RetryPolicy retry() {
        return retry;
    }

    public Map<String, String> defaultHeaders() {
        return defaultHeaders;
    }

    public boolean followRedirects() {
        return followRedirects;
    }

    /**
     * Whether a credential was configured.
     *
     * <p>Says a credential is <em>present</em>, not that it is valid; only a
     * request can establish that.
     */
    public boolean isAuthenticated() {
        return apiKey != null || bearerToken != null;
    }

    /** Masks both credentials, so logging a client cannot leak one. */
    @Override
    public String toString() {
        return "EventiumOptions{baseUrl=" + baseUrl
                + ", apiKey=" + (apiKey == null ? "null" : Redaction.mask(apiKey))
                + ", bearerToken=" + (bearerToken == null ? "null" : Redaction.mask(bearerToken))
                + ", connectTimeout=" + connectTimeout
                + ", requestTimeout=" + requestTimeout
                + ", streamTimeout=" + streamTimeout
                + ", retry=" + retry
                + ", followRedirects=" + followRedirects
                + '}';
    }

    // -- helpers --------------------------------------------------------

    private static String clean(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        return text.isEmpty() ? null : text;
    }

    private static Duration requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new EventiumConfigException(name + " must be a positive duration");
        }
        return value;
    }

    static String normaliseBaseUrl(String value) {
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            throw new EventiumConfigException(
                    "baseUrl must be an absolute http(s) URL, received " + value);
        }
        String scheme = uri.getScheme();
        if (scheme == null
                || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new EventiumConfigException(
                    "baseUrl must be an http(s) URL, received " + value);
        }
        if (uri.getHost() == null) {
            throw new EventiumConfigException("baseUrl must include a host, received " + value);
        }
        if (uri.getQuery() != null || uri.getFragment() != null) {
            throw new EventiumConfigException(
                    "baseUrl must not carry a query string or fragment");
        }
        // Trailing slashes are stripped so joining a path cannot double one.
        String text = value;
        while (text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        return text;
    }

    private static void assertTransportIsSafe(String baseUrl, boolean hasCredential) {
        URI uri = URI.create(baseUrl);
        if ("https".equalsIgnoreCase(uri.getScheme()) || !hasCredential) {
            return;
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (LOCAL_HOSTS.contains(host)) {
            return;
        }
        throw new EventiumConfigException(
                "Refusing to send an Eventium credential over plaintext http:// to "
                        + host + ". Use https://, or point baseUrl at localhost for a "
                        + "local gateway.");
    }

    // -- builder --------------------------------------------------------

    /** Builder for {@link EventiumOptions}. */
    public static final class Builder {
        private String apiKey;
        private String bearerToken;
        private String baseUrl;
        private Duration connectTimeout = Duration.ofSeconds(10);
        private Duration requestTimeout = Duration.ofSeconds(60);
        private Duration streamTimeout = Duration.ofMinutes(5);
        private RetryPolicy retry;
        private boolean followRedirects;
        private final Map<String, String> defaultHeaders = new LinkedHashMap<>();
        private Function<String, String> env;

        private Builder() {
        }

        /** Sent as {@code X-Api-Key}. Falls back to {@code EVENTIUM_API_KEY}. */
        public Builder apiKey(String value) {
            this.apiKey = value;
            return this;
        }

        /** Sent as {@code Authorization: Bearer}. Falls back to the environment. */
        public Builder bearerToken(String value) {
            this.bearerToken = value;
            return this;
        }

        public Builder baseUrl(String value) {
            this.baseUrl = value;
            return this;
        }

        public Builder connectTimeout(Duration value) {
            this.connectTimeout = value;
            return this;
        }

        public Builder requestTimeout(Duration value) {
            this.requestTimeout = value;
            return this;
        }

        public Builder streamTimeout(Duration value) {
            this.streamTimeout = value;
            return this;
        }

        public Builder retry(RetryPolicy value) {
            this.retry = value;
            return this;
        }

        public Builder maxRetries(int value) {
            this.retry = RetryPolicy.defaults().withMaxRetries(value);
            return this;
        }

        /**
         * A header added to every request.
         *
         * <p>A credential header is refused: it would bypass redaction and the
         * plaintext check.
         */
        public Builder header(String name, String value) {
            this.defaultHeaders.put(name, value);
            return this;
        }

        /** Off by default; a cross-origin hop is never followed regardless. */
        public Builder followRedirects(boolean value) {
            this.followRedirects = value;
            return this;
        }

        /** Overrides the environment lookup. For tests. */
        Builder env(Function<String, String> value) {
            this.env = value;
            return this;
        }

        public EventiumOptions build() {
            return new EventiumOptions(this);
        }
    }
}
