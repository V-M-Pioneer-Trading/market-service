package de.vnm.market.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.vnm.market.client.WaypointClient;
import de.vnm.market.service.WaypointCoordinates;
import java.net.URI;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Wires the reading of waypoint coordinates. The address is navigation-service's name in
 * production and in compose. The timer is on unless
 * {@code market.waypoint-coordinates.enabled=false}, which only tests set.
 */
@Configuration
public class WaypointCoordinatesConfig {

    private static final URI NAVIGATION = URI.create("http://navigation-service:8080/api/navigation/v1");
    private static final long INTERVAL_MS = 60_000;

    @Bean
    public WaypointClient waypointClient(ObjectMapper mapper) {
        return new WaypointClient(NAVIGATION, mapper);
    }

    @Component
    @ConditionalOnProperty(name = "market.waypoint-coordinates.enabled", havingValue = "true", matchIfMissing = true)
    static class Timer {

        private final WaypointCoordinates coordinates;

        Timer(WaypointCoordinates coordinates) {
            this.coordinates = coordinates;
        }

        @Scheduled(fixedDelay = INTERVAL_MS)
        void pass() {
            coordinates.pass();
        }
    }
}
