package de.vnm.market.repository;

import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;
import java.time.Instant;
import java.util.Optional;
import org.bson.Document;
import org.springframework.stereotype.Repository;

/**
 * The one document of {@code universe_state}: which game reset the stored data belongs to; and the
 * emptying of everything else. It is the only collection a reset does not empty.
 */
@Repository
public class UniverseStateRepository {

    static final String COLLECTION = "universe_state";
    private static final String ID = "universe";
    private static final String RESET_DATE = "resetDate";

    private final MongoDatabase database;

    public UniverseStateRepository(MongoDatabase database) {
        this.database = database;
    }

    /** The reset date the store was last emptied for, or empty when none is stored. */
    public Optional<Instant> resetDate() {
        Document state = database.getCollection(COLLECTION).find(Filters.eq(ID)).first();
        return Optional.ofNullable(state).map(document -> Instant.parse(document.getString(RESET_DATE)));
    }

    public void save(Instant resetDate) {
        database.getCollection(COLLECTION).replaceOne(Filters.eq(ID),
                new Document("_id", ID).append(RESET_DATE, resetDate.toString()),
                new ReplaceOptions().upsert(true));
    }

    /**
     * Deletes every document of every collection but this one and MongoDB's own. The collections
     * are listed here and now, so none can be forgotten; they stay, and so do their indexes.
     */
    public void empty() {
        for (String name : database.listCollectionNames()) {
            if (!name.equals(COLLECTION) && !name.startsWith("system.")) {
                database.getCollection(name).deleteMany(new Document());
            }
        }
    }
}
