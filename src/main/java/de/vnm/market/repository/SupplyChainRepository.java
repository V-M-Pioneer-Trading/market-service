package de.vnm.market.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.ReplaceOptions;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.Document;
import org.springframework.stereotype.Repository;

/**
 * The {@code supply_chain} collection: one document, the game's whole map and the reset date it was
 * read for. A game reset empties it with everything else.
 */
@Repository
public class SupplyChainRepository {

    static final String COLLECTION = "supply_chain";
    private static final String ID = "supplyChain";

    private final MongoDatabase database;

    public SupplyChainRepository(MongoDatabase database) {
        this.database = database;
    }

    /** The reset date of the stored chain, or empty when none is stored. */
    public Optional<Instant> resetDate() {
        return Optional.ofNullable(chains().find(Filters.eq(ID)).projection(Projections.include("resetDate")).first())
                .map(document -> Instant.parse(document.getString("resetDate")));
    }

    /** What each produced good is made from, or empty when no chain is stored. */
    public Optional<Map<String, List<String>>> find() {
        return Optional.ofNullable(chains().find(Filters.eq(ID)).first()).map(document -> {
            Map<String, List<String>> chain = new LinkedHashMap<>();
            for (Document good : document.getList("goods", Document.class)) {
                chain.put(good.getString("symbol"), good.getList("madeFrom", String.class));
            }
            return chain;
        });
    }

    /** Callers write inside {@link UniverseStateRepository#unlessReset}. */
    public void save(Instant resetDate, Map<String, List<String>> chain) {
        List<Document> goods = chain.entrySet().stream()
                .map(good -> new Document("symbol", good.getKey()).append("madeFrom", good.getValue()))
                .toList();
        chains().replaceOne(Filters.eq(ID),
                new Document("_id", ID).append("resetDate", resetDate.toString()).append("goods", goods),
                new ReplaceOptions().upsert(true));
    }

    private MongoCollection<Document> chains() {
        return database.getCollection(COLLECTION);
    }
}
