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
 *
 * <p>The reset lock: {@link #resetTo} and {@link #unlessReset} exclude each other, so data read from
 * the game before a reset can never be written after it. Everything that stores game data writes
 * through {@code unlessReset}. One instance of the service runs, so a lock in it is enough.
 */
@Repository
public class UniverseStateRepository {

    static final String COLLECTION = "universe_state";
    private static final String ID = "universe";
    private static final String RESET_DATE = "resetDate";
    private static final String EMPTIED_AT = "emptiedAt";

    private final MongoDatabase database;

    public UniverseStateRepository(MongoDatabase database) {
        this.database = database;
    }

    /** @param emptiedAt when that was, or null: a document written before it was recorded */
    public record State(Instant resetDate, Instant emptiedAt) {
    }

    /** What the stored data belongs to, or empty when no reset date is stored. */
    public Optional<State> state() {
        Document state = database.getCollection(COLLECTION).find(Filters.eq(ID)).first();
        return Optional.ofNullable(state).map(document -> {
            String emptiedAt = document.getString(EMPTIED_AT);
            return new State(Instant.parse(document.getString(RESET_DATE)),
                    emptiedAt == null ? null : Instant.parse(emptiedAt));
        });
    }

    /** The reset date the store was last emptied for, or empty when none is stored. */
    public Optional<Instant> resetDate() {
        return state().map(State::resetDate);
    }

    /** Empties the stored data, then records the reset it now belongs to. */
    public synchronized void resetTo(Instant resetDate) {
        empty();
        save(resetDate);
    }

    /**
     * Runs {@code write} only if the stored reset date still is {@code dateBefore}, which the caller
     * read before it asked for the data. No reset can happen while {@code write} runs; never call
     * the game inside it.
     */
    public synchronized void unlessReset(Optional<Instant> dateBefore, Runnable write) {
        if (resetDate().equals(dateBefore)) {
            write.run();
        }
    }

    /** Also records when: {@code emptiedAt}, so a copy from elsewhere can skip rows read before. */
    public void save(Instant resetDate) {
        database.getCollection(COLLECTION).replaceOne(Filters.eq(ID),
                new Document("_id", ID).append(RESET_DATE, resetDate.toString())
                        .append(EMPTIED_AT, Instant.now().toString()),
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
