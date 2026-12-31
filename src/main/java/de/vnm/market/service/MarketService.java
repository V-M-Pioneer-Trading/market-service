package de.vnm.market.service;

import de.vnm.market.auth.Session;
import de.vnm.market.client.SpaceTradersClient;
import de.vnm.market.exception.ApiException;
import de.vnm.market.model.Market;
import de.vnm.market.model.SystemMarkets;
import de.vnm.market.repository.MarketRepository;
import de.vnm.market.repository.UniverseStateRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Who gets which market, with navigation-service's rules. A visitor gets the stored one at any age
 * and can never cause a game call (auth-design.md decision 3); nothing stored is a 401. A verified
 * session gets the stored one while the game was asked within {@link #FRESH}, else one live read;
 * {@code forceRefresh} always reads live. A live read answers what the game said just now; what is
 * stored of it is the repository's rule.
 */
@Service
public class MarketService {

    /** Measured from the last time the game was asked, with prices or without. */
    private static final Duration FRESH = Duration.ofSeconds(60);

    private final MarketRepository markets;
    private final UniverseStateRepository universe;
    private final SpaceTradersClient gateway;
    private final SingleFlight<Read> flight = new SingleFlight<>();

    /** @param live whether the game was asked, not only the store */
    private record Read(Market market, boolean live) {
    }

    public MarketService(MarketRepository markets, UniverseStateRepository universe, SpaceTradersClient gateway) {
        this.markets = markets;
        this.universe = universe;
        this.gateway = gateway;
    }

    /**
     * @param session             the verified caller, or null for a visitor
     * @param callerAuthorization the caller's {@code Authorization} header, forwarded unchanged so
     *                            st-gateway can assign the queue lane; null for a visitor
     */
    public Market market(String waypointSymbol, Session session, boolean forceRefresh, String callerAuthorization) {
        String system = Symbols.systemOf(waypointSymbol);
        if (!forceRefresh) {
            Optional<MarketRepository.Stored> stored = markets.find(waypointSymbol);
            if (stored.isPresent() && (session == null || isFresh(stored.get()))) {
                return stored.get().market();
            }
        }
        if (session == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED,
                    "No cached data for market " + waypointSymbol + "; sign in to fetch it live");
        }
        // Concurrent misses for one symbol share one game call and one write. A forced read may
        // have joined a flight that ended at the store: it asks again.
        Read read;
        do {
            read = flight.run(waypointSymbol, () -> {
                if (!forceRefresh) {
                    // A flight that finished just before this one was elected has stored the row.
                    Optional<MarketRepository.Stored> stored = markets.find(waypointSymbol);
                    if (stored.isPresent() && isFresh(stored.get())) {
                        return new Read(stored.get().market(), false);
                    }
                }
                // Read before the call: with the store down no call is spent, and a reset during
                // the call keeps the old universe's answer out of the store.
                Optional<Instant> resetDate = universe.resetDate();
                Market market = gateway.fetchMarket(system, waypointSymbol, callerAuthorization);
                universe.unlessReset(resetDate, () -> markets.save(system, market, market.readAt()));
                return new Read(market, true);
            });
        } while (forceRefresh && !read.live());
        return read.market();
    }

    /** Stored only, for everybody. */
    public SystemMarkets system(String systemSymbol) {
        return new SystemMarkets(systemSymbol, markets.inSystem(Symbols.requireSystem(systemSymbol)));
    }

    private static boolean isFresh(MarketRepository.Stored stored) {
        return !stored.checkedAt().isBefore(Instant.now().minus(FRESH))
                && !MarketRepository.isFuture(stored.checkedAt());
    }
}
