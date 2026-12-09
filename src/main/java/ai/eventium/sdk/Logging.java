package ai.eventium.sdk;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Logging through {@code java.util.logging}.
 *
 * <p>Chosen so the SDK adds no logging dependency: a host application can
 * bridge JUL to whatever it already uses (SLF4J's {@code jul-to-slf4j}, Log4j's
 * JUL adapter, or the JDK's own configuration). Shipping SLF4J would make this
 * client the reason someone has two logging facades on their classpath.
 *
 * <p>Nothing here ever writes a credential: every header map and body goes
 * through {@link Redaction} first. Request detail is {@code FINE}, retries are
 * {@code INFO}, and a refused redirect is {@code WARNING}.
 *
 * <pre>{@code
 * Logger.getLogger("ai.eventium.sdk").setLevel(Level.FINE);
 * }</pre>
 */
final class Logging {

    private static final Logger LOG = Logger.getLogger("ai.eventium.sdk");

    private Logging() {
    }

    static void request(String method, URI uri, Map<String, String> headers, Object body) {
        if (!LOG.isLoggable(Level.FINE)) {
            return;
        }
        LOG.fine(() -> "eventium request method=" + method
                + " url=" + uri
                + " headers=" + Redaction.headers(headers)
                + " body=" + (body == null ? "null" : Redaction.body(body)));
    }

    static void response(String method, String path, int status, String requestId) {
        if (!LOG.isLoggable(Level.FINE)) {
            return;
        }
        LOG.fine(() -> "eventium response method=" + method
                + " path=" + path + " status=" + status + " request_id=" + requestId);
    }

    static void retry(String method, String path, int attempt, Duration wait, String reason) {
        if (!LOG.isLoggable(Level.INFO)) {
            return;
        }
        LOG.info(() -> "eventium retry method=" + method
                + " path=" + path + " attempt=" + attempt
                + " sleeping=" + wait.toMillis() + "ms reason=" + reason);
    }

    static void warn(String message) {
        LOG.warning(message);
    }
}
