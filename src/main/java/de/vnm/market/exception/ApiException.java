package de.vnm.market.exception;

import java.util.Map;
import org.springframework.http.HttpStatusCode;

/**
 * Any failure this service turns into a deliberate HTTP status (navigation-service's). The status
 * is an {@link HttpStatusCode} because a relayed one is whatever st-gateway sent, with the
 * gateway's message and pacing headers (meta's {@code docs/design/upstream-errors.md}).
 */
public class ApiException extends RuntimeException {

    private final HttpStatusCode status;

    /** Pacing headers to relay ({@code Retry-After}, {@code X-RateLimit-*}); empty for anything else. */
    private final Map<String, String> headers;

    public ApiException(HttpStatusCode status, String message) {
        this(status, message, Map.of());
    }

    public ApiException(HttpStatusCode status, String message, Map<String, String> headers) {
        super(message);
        this.status = status;
        this.headers = Map.copyOf(headers);
    }

    public HttpStatusCode getStatus() {
        return status;
    }

    public Map<String, String> getHeaders() {
        return headers;
    }
}
