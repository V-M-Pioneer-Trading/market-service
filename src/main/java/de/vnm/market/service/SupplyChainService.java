package de.vnm.market.service;

import de.vnm.market.client.SpaceTradersClient;
import de.vnm.market.model.Market;
import de.vnm.market.model.SupplyChain;
import de.vnm.market.model.SupplyChainGood;
import de.vnm.market.model.TradeGood;
import de.vnm.market.repository.MarketRepository;
import de.vnm.market.repository.SupplyChainRepository;
import de.vnm.market.repository.UniverseStateRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * The game's supply chain: read once per universe by {@link #poll}, answered from the store only.
 * The stored reset date says which universe the data is of (the reset watcher's).
 */
@Service
public class SupplyChainService {

    private static final Logger log = LoggerFactory.getLogger(SupplyChainService.class);

    /** The pause after a failed read: doubled after each further one, up to the longest. */
    private static final Duration FIRST_PAUSE = Duration.ofMinutes(1);
    private static final Duration LONGEST_PAUSE = Duration.ofHours(1);
    /** The game's chain is a handful of steps and under 200 goods; these only bound bad data. */
    static final int MAX_DEPTH = 20;
    static final int MAX_GOODS = 200;

    private final SpaceTradersClient game;
    private final UniverseStateRepository universe;
    private final SupplyChainRepository chains;
    private final MarketRepository markets;
    private final Clock clock;
    private Duration pause = Duration.ZERO;
    private Instant notBefore = Instant.MIN;
    private boolean storeFailing;

    @Autowired
    public SupplyChainService(SpaceTradersClient game, UniverseStateRepository universe,
            SupplyChainRepository chains, MarketRepository markets) {
        this(game, universe, chains, markets, Clock.systemUTC());
    }

    SupplyChainService(SpaceTradersClient game, UniverseStateRepository universe,
            SupplyChainRepository chains, MarketRepository markets, Clock clock) {
        this.game = game;
        this.universe = universe;
        this.chains = chains;
        this.markets = markets;
        this.clock = clock;
    }

    /**
     * Reads the chain from the game if none of the stored reset date is stored and no pause is
     * running. Never throws. No stored reset date: nothing yet, because storing the first one
     * empties the store.
     *
     * <p>The store is looked at on every call. A failure there costs no game call, so it starts no
     * pause (one WARN per streak), and nothing to read ends a running one.
     */
    public void poll() {
        Optional<Instant> resetDate;
        try {
            resetDate = universe.resetDate();
            if (resetDate.isEmpty() || chains.resetDate().equals(resetDate)) {
                storeFailing = false;
                pause = Duration.ZERO;
                notBefore = Instant.MIN;
                return;
            }
            storeFailing = false;
        } catch (RuntimeException e) {
            if (!storeFailing) {
                log.warn("Looking for the supply chain failed, will retry: {}", e.getMessage());
                storeFailing = true;
            }
            return;
        }
        if (clock.instant().isBefore(notBefore)) {
            return;
        }
        try {
            Map<String, List<String>> chain = game.fetchSupplyChain();
            universe.unlessReset(resetDate, () -> chains.save(resetDate.get(), chain));
            pause = Duration.ZERO;
        } catch (RuntimeException e) {
            pause = pause.isZero() ? FIRST_PAUSE : min(pause.multipliedBy(2), LONGEST_PAUSE);
            notBefore = clock.instant().plus(pause);
            log.warn("Reading the supply chain failed, next try in {} min: {}", pause.toMinutes(), e.getMessage());
        }
    }

    /** Stored data only. */
    public SupplyChain of(String goodSymbol, String systemSymbol) {
        Symbols.requireGood(goodSymbol);
        List<Market> found = systemSymbol == null ? null : markets.inSystem(Symbols.requireSystem(systemSymbol));
        Integer stored = found == null ? null : found.size();
        Optional<Map<String, List<String>>> chain = chains.find();
        if (chain.isEmpty()) {
            return new SupplyChain(goodSymbol, false, systemSymbol, stored, false,
                    List.of(good(goodSymbol, null, found)), null);
        }
        Map<String, List<String>> madeFrom = chain.get();

        // Breadth first, each good once: a cycle ends the walk by itself.
        Map<String, Integer> depths = new LinkedHashMap<>();
        depths.put(goodSymbol, 0);
        List<String> walk = new ArrayList<>(List.of(goodSymbol));
        boolean truncated = false;
        for (int i = 0; i < walk.size(); i++) {
            int depth = depths.get(walk.get(i)) + 1;
            for (String input : madeFrom.getOrDefault(walk.get(i), List.of())) {
                if (depths.containsKey(input)) {
                    continue;
                }
                if (depth > MAX_DEPTH || walk.size() >= MAX_GOODS) {
                    truncated = true;
                    continue;
                }
                depths.put(input, depth);
                walk.add(input);
            }
        }

        List<String> users = madeFrom.entrySet().stream()
                .filter(entry -> entry.getValue().contains(goodSymbol))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
        truncated |= users.size() > MAX_GOODS;

        Function<String, SupplyChainGood> answer =
                symbol -> good(symbol, madeFrom.getOrDefault(symbol, List.of()), found);
        return new SupplyChain(goodSymbol, true, systemSymbol, stored, truncated,
                walk.stream().map(answer).toList(), users.stream().limit(MAX_GOODS).map(answer).toList());
    }

    private static SupplyChainGood good(String symbol, List<String> madeFrom, List<Market> markets) {
        return new SupplyChainGood(symbol, madeFrom,
                markets == null ? null : trading(markets, symbol, Market::exports),
                markets == null ? null : trading(markets, symbol, Market::imports));
    }

    private static List<String> trading(List<Market> markets, String good,
            Function<Market, List<TradeGood>> list) {
        return markets.stream()
                .filter(market -> list.apply(market).stream().anyMatch(traded -> traded.symbol().equals(good)))
                .map(Market::symbol)
                .toList();
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }
}
