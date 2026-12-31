package de.vnm.market.service;

import de.vnm.market.model.Market;
import de.vnm.market.model.MarketTradeGood;
import de.vnm.market.model.PriceHistory;
import de.vnm.market.model.PricePoint;
import de.vnm.market.model.PriceSeries;
import de.vnm.market.model.SystemPriceHistory;
import de.vnm.market.repository.MarketRepository;
import de.vnm.market.repository.PriceHistoryRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** The two reads of the price history, stored only and for everybody: never a game call. */
@Service
public class PriceHistoryService {

    static final int MARKET_LIMIT = 1000;
    static final int SYSTEM_LIMIT = 2000;
    private static final Duration DEFAULT_WINDOW = Duration.ofHours(24);
    private static final Pattern GOOD = Pattern.compile("[A-Z0-9_]{1,64}");

    private final PriceHistoryRepository history;
    private final MarketRepository markets;

    public PriceHistoryService(PriceHistoryRepository history, MarketRepository markets) {
        this.history = history;
        this.markets = markets;
    }

    public PriceHistory atMarket(String waypointSymbol, String goodSymbol) {
        Symbols.systemOf(waypointSymbol);
        requireGood(goodSymbol);
        PriceHistoryRepository.Points found = history.atMarket(waypointSymbol, goodSymbol, MARKET_LIMIT);
        Instant lastSeen = markets.find(waypointSymbol)
                .map(stored -> lastSeen(stored.market(), goodSymbol))
                .orElse(null);
        return new PriceHistory(waypointSymbol, goodSymbol, lastSeen, found.truncated(), found.points());
    }

    /** @param from null: 24 hours before {@code to}; @param to null: now. Both ISO-8601 instants. */
    public SystemPriceHistory inSystem(String systemSymbol, String goodSymbol, String from, String to) {
        Symbols.requireSystem(systemSymbol);
        requireGood(goodSymbol);
        Instant end = to == null ? Instant.now() : instant(to, "to");
        Instant start = from == null ? end.minus(DEFAULT_WINDOW) : instant(from, "from");
        if (start.isAfter(end)) {
            throw new IllegalArgumentException("Invalid window: from is after to");
        }
        PriceHistoryRepository.Window window =
                history.inSystem(systemSymbol, goodSymbol, start, end, SYSTEM_LIMIT);
        Map<String, Market> stored = markets.inSystem(systemSymbol).stream()
                .collect(Collectors.toMap(Market::symbol, Function.identity()));
        // Both parts of the window are oldest first, and the one before it comes first.
        Map<String, List<PricePoint>> byMarket = window.points().stream().collect(Collectors.groupingBy(
                PriceHistoryRepository.At::waypointSymbol, TreeMap::new,
                Collectors.mapping(PriceHistoryRepository.At::point, Collectors.toList())));
        return new SystemPriceHistory(systemSymbol, goodSymbol, window.from(), end, window.truncated(),
                byMarket.entrySet().stream()
                        .map(entry -> new PriceSeries(entry.getKey(),
                                lastSeen(stored.get(entry.getKey()), goodSymbol), entry.getValue()))
                        .toList());
    }

    /** When the stored price of the good was read; null when none is stored. */
    private static Instant lastSeen(Market market, String goodSymbol) {
        boolean listed = market != null && market.tradeGoods() != null && market.tradeGoods().stream()
                .map(MarketTradeGood::symbol).anyMatch(goodSymbol::equals);
        return listed ? market.readAt() : null;
    }

    private static void requireGood(String goodSymbol) {
        // The refused text is not repeated: the message is logged.
        if (!GOOD.matcher(goodSymbol).matches()) {
            throw new IllegalArgumentException("Invalid good symbol");
        }
    }

    /** A year of four digits, so that every instant taken fits the store's date. */
    private static Instant instant(String value, String name) {
        try {
            if (value.length() <= 40 && value.matches("\\d{4}-.*")) {
                return Instant.parse(value);
            }
        } catch (DateTimeParseException e) {
            // Refused below.
        }
        throw new IllegalArgumentException("Invalid " + name + ": expected an ISO-8601 instant");
    }
}
