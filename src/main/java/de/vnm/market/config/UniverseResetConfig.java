package de.vnm.market.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.vnm.market.client.AuthStatusClient;
import de.vnm.market.service.UniverseResetWatcher;
import java.net.URI;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Wires the reset watcher (meta#479). The status URL is derived from
 * {@code AUTH_INTROSPECTION_URL}, whose path must end in {@value #INTROSPECT}: that suffix becomes
 * {@value #STATUS}. Any other URL refuses to start, because a guessed path would silently disable
 * the detection. The timer is on unless {@code market.reset-watch.enabled=false}, which only
 * tests set.
 */
@Configuration
public class UniverseResetConfig {

    static final String INTROSPECT = "/introspect";
    static final String STATUS = "/status";
    private static final String ENV_URL = "AUTH_INTROSPECTION_URL";
    private static final long INTERVAL_MS = 60_000;

    @Bean
    public AuthStatusClient authStatusClient(Environment environment, ObjectMapper mapper) {
        return new AuthStatusClient(statusUrl(environment.getProperty(ENV_URL)), mapper);
    }

    static URI statusUrl(String introspectionUrl) {
        String url = introspectionUrl == null ? "" : introspectionUrl;
        if (!url.endsWith(INTROSPECT)) {
            throw new IllegalStateException(ENV_URL + " must end in " + INTROSPECT
                    + ": the universe reset check reads the sibling " + STATUS);
        }
        return URI.create(url.substring(0, url.length() - INTROSPECT.length()) + STATUS);
    }

    @Component
    @ConditionalOnProperty(name = "market.reset-watch.enabled", havingValue = "true", matchIfMissing = true)
    static class Timer {

        private final UniverseResetWatcher watcher;

        Timer(UniverseResetWatcher watcher) {
            this.watcher = watcher;
        }

        @Scheduled(initialDelay = 0, fixedDelay = INTERVAL_MS)
        void poll() {
            watcher.poll();
        }
    }
}
