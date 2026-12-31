package de.vnm.market.repository;

import com.mongodb.client.ClientSession;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import de.vnm.market.model.Market;
import de.vnm.market.model.MarketTradeGood;
import de.vnm.market.model.TradeGood;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;

/**
 * The {@code markets} collection, one document per waypoint. {@code goods} (the prices) is absent
 * when none is known. One index, on {@code system}.
 */
@Repository
public class MarketRepository {

    static final String COLLECTION = "markets";

    /** @param checkedAt when the game was last asked, whether or not it sent prices */
    public record Stored(Market market, Instant checkedAt) {
    }

    /** How far a read time may be ahead of this server's clock. A later one is a wrong clock's. */
    private static final Duration CLOCK_TOLERANCE = Duration.ofMinutes(1);
    private static final Logger log = LoggerFactory.getLogger(MarketRepository.class);

    private final MongoClient client;
    private final MongoDatabase database;
    private final PriceHistoryRepository history;
    private final OpportunityRepository opportunities;
    private volatile boolean indexed;

    public MarketRepository(MongoClient client, MongoDatabase database, PriceHistoryRepository history,
            OpportunityRepository opportunities) {
        this.opportunities = opportunities;
        this.client = client;
        this.database = database;
        this.history = history;
    }

    public Optional<Stored> find(String symbol) {
        return Optional.ofNullable(markets().find(Filters.eq(symbol)).first())
                .map(document -> new Stored(market(document), document.getDate("checkedAt").toInstant()));
    }

    /** The stored markets of one system, sorted by waypoint symbol. */
    public List<Market> inSystem(String systemSymbol) {
        // Made on the first read, not at startup; a reset keeps it.
        if (!indexed) {
            markets().createIndex(Indexes.ascending("system"));
            indexed = true;
        }
        List<Market> found = new ArrayList<>();
        for (Document document : markets().find(Filters.eq("system", systemSymbol)).sort(Sorts.ascending("_id"))) {
            found.add(market(document));
        }
        return found;
    }

    /** The systems with a stored market whose symbol is not among {@code waypointSymbols}. */
    public List<String> systemsOfAllBut(Set<String> waypointSymbols) {
        return markets().distinct("system", Filters.nin("_id", waypointSymbols), String.class)
                .into(new ArrayList<>());
    }

    /**
     * The one rule of saving: a market without prices never replaces stored prices (meta#464). The
     * row then keeps its goods and {@code readAt}, and only {@code checkedAt} moves. Prices never
     * replace later read ones either. Callers write inside
     * {@link UniverseStateRepository#unlessReset}, which also keeps two writes apart.
     *
     * <p>Prices, their history points and the opportunities with this market are written in one
     * transaction, so the last point of a good is always its stored price and no row is of an
     * older one. {@code history} marks a row whose prices have their points;
     * a row written before the history, or by an older image, gets them all with its next save.
     *
     * <p>A stored read time in the future is not "later": the next priced read replaces that row
     * and removes the market's points after its own read time.
     */
    public void save(String systemSymbol, Market market, Instant checkedAt) {
        save(systemSymbol, market, checkedAt, market.readAt());
    }

    /** @param cut over a row read in the future, the market's points after this go */
    private void save(String systemSymbol, Market market, Instant checkedAt, Instant cut) {
        if (market.tradeGoods() == null && markets().updateOne(
                Filters.and(Filters.eq(market.symbol()), Filters.exists("goods")),
                Updates.set("checkedAt", Date.from(checkedAt))).getMatchedCount() > 0) {
            return;
        }
        if (market.tradeGoods() == null) {
            markets().replaceOne(Filters.eq(market.symbol()), document(systemSymbol, market, checkedAt),
                    new ReplaceOptions().upsert(true));
            return;
        }
        history.ensureIndexes();
        opportunities.ensureIndexes();
        // No retry of the whole transaction: it would hold the reset lock and a request thread.
        try (ClientSession session = client.startSession()) {
            session.startTransaction();
            Document stored = markets().find(session, Filters.eq(market.symbol())).first();
            boolean priced = stored != null && stored.containsKey("goods");
            boolean ahead = priced && isFuture(stored.getDate("readAt").toInstant());
            if (ahead) {
                log.warn("Stored read time of {} is in the future; replaced", market.symbol());
                history.deleteAfter(session, market.symbol(), cut, market.readAt(), market.tradeGoods());
            } else if (priced && stored.getDate("readAt").after(Date.from(market.readAt()))) {
                return; // Closing the session ends the transaction.
            }
            history.record(session, systemSymbol, market.symbol(), market.readAt(), market.tradeGoods(),
                    priced && !ahead && stored.getBoolean("history", false)
                            ? market(stored).tradeGoods() : List.of());
            markets().replaceOne(session, Filters.eq(market.symbol()),
                    document(systemSymbol, market, checkedAt).append("history", true),
                    new ReplaceOptions().upsert(true));
            List<Market> others = new ArrayList<>();
            markets().find(session, Filters.eq("system", systemSymbol))
                    .forEach(document -> others.add(market(document)));
            opportunities.update(session, systemSymbol, market, others);
            session.commitTransaction();
        }
    }

    /**
     * Saves a market somebody else read at {@code market.readAt()}, if it says more than the stored
     * one: a later read, or prices where none are stored. Never one without prices over stored
     * prices, and never one read in the future. Callers write as for {@link #save}.
     *
     * <p>A copied row may be old, so over a row read in the future it removes only the points from
     * the future: real points after its read time stay.
     *
     * @return whether it was saved
     */
    public boolean copy(String systemSymbol, Market market) {
        if (isFuture(market.readAt())) {
            log.warn("Read time of {} to copy is in the future; skipped", market.symbol());
            return false;
        }
        Instant checkedAt = market.readAt();
        Optional<Stored> stored = find(market.symbol());
        if (stored.isPresent()) {
            boolean priced = market.tradeGoods() != null;
            boolean storedPriced = stored.get().market().tradeGoods() != null;
            Instant storedReadAt = stored.get().market().readAt();
            boolean later = isFuture(storedReadAt) || market.readAt().isAfter(storedReadAt);
            if (priced == storedPriced ? !later : storedPriced) {
                return false;
            }
            if (stored.get().checkedAt().isAfter(checkedAt) && !isFuture(stored.get().checkedAt())) {
                checkedAt = stored.get().checkedAt();
            }
        }
        save(systemSymbol, market, checkedAt, latestCredible());
        return true;
    }

    /** Whether a time is further ahead of this server's clock than {@link #CLOCK_TOLERANCE}. */
    public static boolean isFuture(Instant time) {
        return time.isAfter(latestCredible());
    }

    private static Instant latestCredible() {
        return Instant.now().plus(CLOCK_TOLERANCE);
    }

    private MongoCollection<Document> markets() {
        return database.getCollection(COLLECTION);
    }

    private static Document document(String systemSymbol, Market market, Instant checkedAt) {
        Document document = new Document("_id", market.symbol())
                .append("system", systemSymbol)
                .append("readAt", Date.from(market.readAt()))
                .append("checkedAt", Date.from(checkedAt))
                .append("imports", symbols(market.imports()))
                .append("exports", symbols(market.exports()))
                .append("exchange", symbols(market.exchange()));
        if (market.tradeGoods() != null) {
            document.append("goods", market.tradeGoods().stream().map(MarketRepository::document).toList());
        }
        return document;
    }

    private static Document document(MarketTradeGood good) {
        Document document = new Document("symbol", good.symbol())
                .append("type", good.type())
                .append("tradeVolume", good.tradeVolume())
                .append("purchasePrice", good.purchasePrice())
                .append("sellPrice", good.sellPrice());
        if (good.supply() != null) {
            document.append("supply", good.supply());
        }
        if (good.activity() != null) {
            document.append("activity", good.activity());
        }
        return document;
    }

    private static Market market(Document document) {
        List<Document> goods = document.getList("goods", Document.class);
        return new Market(document.getString("_id"), document.getDate("readAt").toInstant(),
                goods(document, "imports"), goods(document, "exports"), goods(document, "exchange"),
                goods == null ? null : goods.stream().map(good -> new MarketTradeGood(
                        good.getString("symbol"), good.getString("type"), good.getInteger("tradeVolume"),
                        good.getString("supply"), good.getString("activity"),
                        good.getInteger("purchasePrice"), good.getInteger("sellPrice"))).toList());
    }

    private static List<String> symbols(List<TradeGood> goods) {
        return goods.stream().map(TradeGood::symbol).toList();
    }

    private static List<TradeGood> goods(Document document, String field) {
        return document.getList(field, String.class).stream().map(TradeGood::new).toList();
    }
}
