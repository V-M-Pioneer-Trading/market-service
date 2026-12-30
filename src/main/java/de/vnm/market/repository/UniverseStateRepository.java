package de.vnm.market.repository;

import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import java.time.Instant;
import java.util.Optional;
import org.bson.Document;
import org.springframework.stereotype.Repository;

/**
 * The one document of {@code universe_state}: which game reset the stored data belongs to. It is
 * the only collection a reset does not empty.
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
}
