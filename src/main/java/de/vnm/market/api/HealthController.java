package de.vnm.market.api;

import de.vnm.market.introspection.web.IgnoreCredentials;
import de.vnm.market.service.StoreProbe;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Liveness, mounted bare (the deploy's own check, compose) and under {@code /api/market}
 * (production routes only configured path patterns). Always 200, from memory: the deploy fails
 * on a slow or non-2xx answer, and a store outage is not a reason to restart the container.
 *
 * <p>Declared {@link IgnoreCredentials}: the {@code Authorization} header is never read and
 * auth-service is never asked, so health keeps answering while auth-service is down.
 */
@RestController
public class HealthController {

    /** @param store {@code up} or {@code down}, as of the last probe. */
    public record Health(String status, String store) {
    }

    private final StoreProbe store;

    public HealthController(StoreProbe store) {
        this.store = store;
    }

    @IgnoreCredentials
    @GetMapping({"/health", "/api/market/health"})
    public Health health() {
        return new Health("ok", store.up() ? "up" : "down");
    }
}
