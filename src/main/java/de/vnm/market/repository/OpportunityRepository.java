package de.vnm.market.repository;

import com.mongodb.ReadConcern;
import com.mongodb.TransactionOptions;
import com.mongodb.client.ClientSession;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.DeleteOneModel;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexModel;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.ReplaceOneModel;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.WriteModel;
import de.vnm.market.model.Market;
import de.vnm.market.model.MarketTradeGood;
import de.vnm.market.model.Opportunity;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.bson.Document;
import org.springframework.stereotype.Repository;

/**
 * The {@code opportunities} collection, one document per good and ordered pair of markets whose
 * difference is above zero. Written only by {@link MarketRepository#save}, in its transaction.
 * A row holds what follows from the two prices; when they were read is joined on reading, so a
 * read that finds the same prices writes no row.
 *
 * <p>A good is bought where its type is {@code EXPORT} or {@code EXCHANGE}, at the purchase price,
 * and sold where it is {@code IMPORT} or {@code EXCHANGE}, at the sell price.
 *
 * <p>A row names the system of both ends. Only pairs inside one system are made so far.
 */
@Repository
public class OpportunityRepository {

    private static final String COLLECTION = "opportunities";

    /** @param truncated whether the limit left some out; no row has a distance yet */
    public record Top(List<Opportunity> opportunities, boolean truncated) {
    }

    private final MongoClient client;
    private final MongoDatabase database;
    private volatile boolean indexed;

    public OpportunityRepository(MongoClient client, MongoDatabase database) {
        this.client = client;
        this.database = database;
    }

    /** Made before the first write, as the history's. */
    void ensureIndexes() {
        if (!indexed) {
            rows().createIndexes(List.of(
                    new IndexModel(Indexes.compoundIndex(Indexes.ascending("buySystem", "sellSystem"),
                            Indexes.descending("difference"), Indexes.ascending("_id"))),
                    new IndexModel(Indexes.ascending("buyAt")),
                    new IndexModel(Indexes.ascending("sellAt"))));
            indexed = true;
        }
    }

    /**
     * Brings the rows with {@code market} at one end up to date against the other markets of its
     * system, writing only those that differ. No other row is touched.
     */
    void update(ClientSession session, String systemSymbol, Market market, List<Market> others) {
        Map<String, Document> wanted = new java.util.HashMap<>();
        for (Market other : others) {
            if (!other.symbol().equals(market.symbol()) && other.tradeGoods() != null) {
                pair(wanted, systemSymbol, market, other);
                pair(wanted, systemSymbol, other, market);
            }
        }
        List<WriteModel<Document>> writes = new ArrayList<>();
        for (Document row : rows().find(session, Filters.or(
                Filters.eq("buyAt", market.symbol()), Filters.eq("sellAt", market.symbol())))) {
            Document now = wanted.get(row.getString("_id"));
            if (now == null) {
                writes.add(new DeleteOneModel<>(Filters.eq(row.getString("_id"))));
            } else if (now.equals(row)) {
                wanted.remove(row.getString("_id"));
            }
        }
        wanted.values().forEach(row -> writes.add(new ReplaceOneModel<>(Filters.eq(row.getString("_id")), row,
                new ReplaceOptions().upsert(true))));
        if (!writes.isEmpty()) {
            rows().bulkWrite(session, writes);
        }
    }

    /**
     * The first {@code limit} rows of a system, the largest difference first, each with the read
     * times of its two markets. Rows and times come from one snapshot, so an age is always that of
     * the price beside it.
     */
    public Top inSystem(String systemSymbol, int limit) {
        try (ClientSession session = client.startSession()) {
            session.startTransaction(TransactionOptions.builder().readConcern(ReadConcern.SNAPSHOT).build());
            List<Document> found = rows()
                    .find(session, Filters.and(Filters.eq("buySystem", systemSymbol),
                            Filters.eq("sellSystem", systemSymbol)))
                    .sort(Sorts.orderBy(Sorts.descending("difference"), Sorts.ascending("_id")))
                    .limit(limit + 1)
                    .into(new ArrayList<>());
            Map<String, Instant> readAt = database.getCollection(MarketRepository.COLLECTION)
                    .find(session, Filters.eq("system", systemSymbol))
                    .projection(Projections.include("readAt"))
                    .into(new ArrayList<>()).stream()
                    .collect(Collectors.toMap(market -> market.getString("_id"),
                            market -> market.getDate("readAt").toInstant()));
            boolean truncated = found.size() > limit;
            return new Top(found.stream().limit(limit)
                    // A reset that is under way may have taken a market before its rows.
                    .filter(row -> readAt.containsKey(row.getString("buyAt"))
                            && readAt.containsKey(row.getString("sellAt")))
                    .map(row -> new Opportunity(row.getString("good"), row.getString("buyAt"),
                            row.getString("sellAt"), row.getInteger("buyPrice"), row.getInteger("sellPrice"),
                            row.getInteger("difference"), row.getInteger("buyVolume"),
                            row.getInteger("sellVolume"), readAt.get(row.getString("buyAt")),
                            readAt.get(row.getString("sellAt")), null))
                    .toList(), truncated);
        }
    }

    /** The rows for buying at {@code from} and selling at {@code to}, by id. */
    private static void pair(Map<String, Document> rows, String systemSymbol, Market from, Market to) {
        Map<String, MarketTradeGood> sold = goods(to);
        for (MarketTradeGood buy : goods(from).values()) {
            MarketTradeGood sell = sold.get(buy.symbol());
            if (sell == null || !is(buy, "EXPORT") || !is(sell, "IMPORT")
                    || sell.sellPrice() <= buy.purchasePrice()) {
                continue;
            }
            String id = buy.symbol() + "|" + from.symbol() + "|" + to.symbol();
            rows.put(id, new Document("_id", id)
                    .append("good", buy.symbol())
                    .append("buySystem", systemSymbol)
                    .append("sellSystem", systemSymbol)
                    .append("buyAt", from.symbol())
                    .append("sellAt", to.symbol())
                    .append("buyPrice", buy.purchasePrice())
                    .append("sellPrice", sell.sellPrice())
                    .append("difference", sell.sellPrice() - buy.purchasePrice())
                    .append("buyVolume", buy.tradeVolume())
                    .append("sellVolume", sell.tradeVolume()));
        }
    }

    private static boolean is(MarketTradeGood good, String type) {
        return good.type().equals(type) || good.type().equals("EXCHANGE");
    }

    /** By symbol; the last one wins, as in the history. */
    private static Map<String, MarketTradeGood> goods(Market market) {
        return market.tradeGoods().stream()
                .collect(Collectors.toMap(MarketTradeGood::symbol, Function.identity(), (first, second) -> second));
    }

    private MongoCollection<Document> rows() {
        return database.getCollection(COLLECTION);
    }
}
