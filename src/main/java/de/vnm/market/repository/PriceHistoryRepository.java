package de.vnm.market.repository;

import com.mongodb.client.ClientSession;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Accumulators;
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexModel;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Sorts;
import de.vnm.market.model.MarketTradeGood;
import de.vnm.market.model.PricePoint;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.stereotype.Repository;

/**
 * The {@code price_history} collection, one document per changed price of one good at one market.
 * Kept until the game resets, which empties it with everything else; no retention. Written only by
 * {@link MarketRepository#save}, in its transaction.
 */
@Repository
public class PriceHistoryRepository {

    private static final String COLLECTION = "price_history";

    /** @param points oldest first; @param truncated whether older ones were left out */
    public record Points(List<PricePoint> points, boolean truncated) {
    }

    private final MongoDatabase database;
    private volatile boolean indexed;

    public PriceHistoryRepository(MongoDatabase database) {
        this.database = database;
    }

    /**
     * One index for each read. Made before the first write, not at startup, which waits for no
     * store; a reset deletes documents only, so they stay.
     */
    void ensureIndexes() {
        if (!indexed) {
            history().createIndexes(List.of(
                    new IndexModel(Indexes.ascending("market", "good", "at")),
                    new IndexModel(Indexes.ascending("system", "good", "at"))));
            indexed = true;
        }
    }

    /** A point for each good whose prices differ from {@code before}, or that is not in it. */
    void record(ClientSession session, String systemSymbol, String waypointSymbol, Instant at,
            List<MarketTradeGood> goods, List<MarketTradeGood> before) {
        Map<String, MarketTradeGood> known = before.stream()
                .collect(Collectors.toMap(MarketTradeGood::symbol, Function.identity(), (first, second) -> second));
        List<Document> points = goods.stream()
                .filter(good -> {
                    MarketTradeGood old = known.get(good.symbol());
                    return old == null || old.purchasePrice() != good.purchasePrice()
                            || old.sellPrice() != good.sellPrice();
                })
                .map(good -> new Document("system", systemSymbol)
                        .append("market", waypointSymbol)
                        .append("good", good.symbol())
                        .append("at", Date.from(at))
                        .append("purchasePrice", good.purchasePrice())
                        .append("sellPrice", good.sellPrice()))
                .toList();
        if (!points.isEmpty()) {
            history().insertMany(session, points);
        }
    }

    /**
     * Removes a market's points after {@code latest}, and those already at {@code readAt} of the
     * {@code goods} about to get a point there.
     */
    void deleteAfter(ClientSession session, String waypointSymbol, Instant latest, Instant readAt,
            List<MarketTradeGood> goods) {
        history().deleteMany(session, Filters.and(Filters.eq("market", waypointSymbol), Filters.or(
                Filters.gt("at", Date.from(latest)),
                Filters.and(Filters.eq("at", Date.from(readAt)),
                        Filters.in("good", goods.stream().map(MarketTradeGood::symbol).toList())))));
    }

    /** The newest {@code limit} points of one good at one market. */
    public Points atMarket(String waypointSymbol, String goodSymbol, int limit) {
        Newest newest = newest(Filters.and(Filters.eq("market", waypointSymbol), Filters.eq("good", goodSymbol)),
                limit);
        return new Points(newest.documents().stream().map(PriceHistoryRepository::point).toList(),
                newest.truncated());
    }

    /** A point with the market it is of. */
    public record At(String waypointSymbol, PricePoint point) {
    }

    /** @param points oldest first; @param from where the window starts: later than asked when truncated */
    public record Window(List<At> points, boolean truncated, Instant from) {
    }

    /**
     * The newest {@code limit} points of one good in a system from {@code from} to {@code to}, and
     * before them each market's last point before {@code from}: the price in force at the start,
     * which a window over changes alone would leave out.
     *
     * <p>The limit is over all markets. When it cuts, the window starts at its oldest kept point,
     * so no market ends on a price that changed since, or drops out.
     */
    public Window inSystem(String systemSymbol, String goodSymbol, Instant from, Instant to, int limit) {
        Bson good = Filters.and(Filters.eq("system", systemSymbol), Filters.eq("good", goodSymbol));
        Newest within = newest(
                Filters.and(good, Filters.gte("at", Date.from(from)), Filters.lte("at", Date.from(to))), limit);
        List<Document> kept = within.documents();
        Instant start = from;
        if (within.truncated()) {
            // Points of the same instant as the newest one left out go with it.
            Date dropped = within.dropped().getDate("at");
            kept = kept.stream().filter(document -> document.getDate("at").after(dropped)).toList();
            start = kept.isEmpty() ? to : kept.get(0).getDate("at").toInstant();
        }
        List<At> found = new ArrayList<>();
        history().aggregate(List.of(
                Aggregates.match(Filters.and(good, Filters.lt("at", Date.from(start)))),
                Aggregates.sort(Sorts.descending("at")),
                Aggregates.group("$market", Accumulators.first("last", "$$ROOT"))))
                .forEach(group -> found.add(at(group.get("last", Document.class))));
        kept.forEach(document -> found.add(at(document)));
        return new Window(found, within.truncated(), start);
    }

    /** @param dropped the newest match left out, or null */
    private record Newest(List<Document> documents, Document dropped) {
        boolean truncated() {
            return dropped != null;
        }
    }

    /** The newest {@code limit} matches, oldest first. */
    private Newest newest(Bson filter, int limit) {
        List<Document> documents = history().find(filter).sort(Sorts.descending("at")).limit(limit + 1)
                .into(new ArrayList<>());
        Document dropped = documents.size() > limit ? documents.remove(limit) : null;
        Collections.reverse(documents);
        return new Newest(documents, dropped);
    }

    private MongoCollection<Document> history() {
        return database.getCollection(COLLECTION);
    }

    private static At at(Document document) {
        return new At(document.getString("market"), point(document));
    }

    private static PricePoint point(Document document) {
        return new PricePoint(document.getDate("at").toInstant(), document.getInteger("purchasePrice"),
                document.getInteger("sellPrice"));
    }
}
