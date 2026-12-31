package de.vnm.market.service;

import de.vnm.market.client.NavigationClient;
import de.vnm.market.model.Market;
import de.vnm.market.repository.MarketRepository;
import de.vnm.market.repository.UniverseStateRepository;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Takes over the market prices navigation-service stores, while the scouts still write there
 * (meta#480; removed once they write here). One pass asks for the known systems, the waypoints of
 * the charted ones and each marketplace's stored market, one after another, and holds one answer
 * at a time.
 */
@Service
public class NavigationCopy {

    private static final Logger log = LoggerFactory.getLogger(NavigationCopy.class);

    private final NavigationClient navigation;
    private final MarketRepository markets;
    private final UniverseStateRepository universe;
    private boolean failing;

    public NavigationCopy(NavigationClient navigation, MarketRepository markets, UniverseStateRepository universe) {
        this.navigation = navigation;
        this.markets = markets;
        this.universe = universe;
    }

    /** One pass. Never throws: a failure is one WARN per streak, then the next pass tries again. */
    public void pass() {
        try {
            // Read before any row: after a reset during the pass nothing more is written. With no
            // date stored the reset check has not run yet, and it would empty the store again.
            Optional<UniverseStateRepository.State> state = universe.state();
            if (state.isEmpty()) {
                return;
            }
            int copied = copy(state.get());
            if (copied > 0) {
                log.info("Copied {} stored markets from navigation-service", copied);
            }
            failing = false;
        } catch (RuntimeException e) {
            if (!failing) {
                log.warn("Copy from navigation-service failed, will retry: {}", e.getMessage());
                failing = true;
            }
        }
    }

    private int copy(UniverseStateRepository.State state) {
        int[] copied = {0};
        for (String system : navigation.chartedSystems()) {
            for (String waypoint : navigation.marketplaces(Symbols.requireSystem(system))) {
                Symbols.systemOf(waypoint); // It goes into a path: checked like a caller's.
                navigation.storedMarket(waypoint)
                        .filter(market -> readSince(market, state.emptiedAt()))
                        .ifPresent(market -> universe.unlessReset(Optional.of(state.resetDate()), () -> {
                            if (markets.copy(system, market)) {
                                copied[0]++;
                            }
                        }));
            }
        }
        return copied[0];
    }

    /** A row from before the store was emptied is the old universe's. */
    private static boolean readSince(Market market, Instant emptiedAt) {
        return emptiedAt == null || !market.readAt().isBefore(emptiedAt);
    }
}
