package de.vnm.market.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.vnm.market.client.NavigationClient;
import de.vnm.market.service.NavigationCopy;
import java.net.URI;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Wires the copy of navigation-service's stored market prices (meta#480; goes with it). The
 * address is its name in production and in compose. The timer is on unless
 * {@code market.navigation-copy.enabled=false}, which only tests set.
 */
@Configuration
public class NavigationCopyConfig {

    private static final URI NAVIGATION = URI.create("http://navigation-service:8080/api/navigation/v1");
    private static final long INTERVAL_MS = 60_000;

    @Bean
    public NavigationClient navigationClient(ObjectMapper mapper) {
        return new NavigationClient(NAVIGATION, mapper);
    }

    @Component
    @ConditionalOnProperty(name = "market.navigation-copy.enabled", havingValue = "true", matchIfMissing = true)
    static class Timer {

        private final NavigationCopy copy;

        Timer(NavigationCopy copy) {
            this.copy = copy;
        }

        @Scheduled(fixedDelay = INTERVAL_MS)
        void pass() {
            copy.pass();
        }
    }
}
