package de.vnm.market.repository;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import de.vnm.market.support.TestEnvironment;
import java.time.Instant;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UniverseStateRepositoryTest {

    private static final MongoClient CLIENT = MongoClients.create(TestEnvironment.uri(TestEnvironment.sharedMongo()));
    private static final MongoDatabase DATABASE = CLIENT.getDatabase("universe-state-test");

    private final UniverseStateRepository repository = new UniverseStateRepository(DATABASE);

    @BeforeEach
    void empty() {
        DATABASE.drop();
    }

    @AfterAll
    static void close() {
        CLIENT.close();
    }

    @Test
    void anEmptyStoreHasNoResetDate() {
        assertThat(repository.resetDate()).isEmpty();
    }

    @Test
    void readsTheStoredResetDate() {
        DATABASE.getCollection("universe_state")
                .insertOne(new Document("_id", "universe").append("resetDate", "2026-12-20T00:00:00Z"));

        assertThat(repository.resetDate()).contains(Instant.parse("2026-12-20T00:00:00Z"));
    }

    @Test
    void aResetRecordsWhenTheStoreWasEmptied() {
        Instant before = Instant.now();

        repository.resetTo(Instant.parse("2026-12-27T00:00:00Z"));

        assertThat(Instant.parse(DATABASE.getCollection("universe_state").find().first().getString("emptiedAt")))
                .isBetween(before, Instant.now());
    }
}
