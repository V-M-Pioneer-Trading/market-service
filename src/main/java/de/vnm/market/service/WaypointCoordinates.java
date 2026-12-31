package de.vnm.market.service;

import de.vnm.market.client.WaypointClient;
import de.vnm.market.model.Position;
import de.vnm.market.repository.MarketRepository;
import de.vnm.market.repository.UniverseStateRepository;
import de.vnm.market.repository.WaypointRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Learns where the markets are, for the distance of an opportunity. One pass asks
 * navigation-service for the listing of each system that has a stored market without
 * coordinates, so an incomplete listing is asked again and a complete one never. It runs beside
 * the price writes: they never wait for it.
 */
@Service
public class WaypointCoordinates {

    private static final Logger log = LoggerFactory.getLogger(WaypointCoordinates.class);

    private final WaypointClient navigation;
    private final WaypointRepository waypoints;
    private final MarketRepository markets;
    private final UniverseStateRepository universe;
    private boolean failing;

    public WaypointCoordinates(WaypointClient navigation, WaypointRepository waypoints, MarketRepository markets,
                               UniverseStateRepository universe) {
        this.navigation = navigation;
        this.waypoints = waypoints;
        this.markets = markets;
        this.universe = universe;
    }

    /** One pass. Never throws: a failure is one WARN per streak, then the next pass tries again. */
    public void pass() {
        try {
            // Read before any call: after a reset nothing of the old answer is written.
            Optional<Instant> resetDate = universe.resetDate();
            Set<String> known = waypoints.known();
            List<String> systems = markets.systemsOfAllBut(known);
            for (String system : systems) {
                List<Position> found = navigation.waypoints(Symbols.requireSystem(system));
                universe.unlessReset(resetDate, () -> waypoints.save(system, found));
            }
            failing = false;
        } catch (RuntimeException e) {
            if (!failing) {
                log.warn("Waypoint coordinates not read, will retry: {}", e.getMessage());
                failing = true;
            }
        }
    }
}
