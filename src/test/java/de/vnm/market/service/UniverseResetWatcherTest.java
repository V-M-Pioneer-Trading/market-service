package de.vnm.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Indexes;
import de.vnm.market.client.AuthStatusClient;
import de.vnm.market.config.MongoSettings;
import de.vnm.market.repository.UniverseStateRepository;
import de.vnm.market.support.StubStatus;
import de.vnm.market.support.TestEnvironment;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.testcontainers.containers.GenericContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

/** {@code poll()} against a stub auth-service and a real MongoDB (meta#479 criterion 3). */
class UniverseResetWatcherTest {

    private static final String STORED = "2026-12-20T00:00:00Z";
    private static final String LATER = "2026-12-27T00:00:00Z";

    private static final StubStatus AUTH = StubStatus.start();
    private static final MongoClient CLIENT =
            MongoClients.create(TestEnvironment.uri(TestEnvironment.sharedMongo()));
    private static final MongoDatabase DATABASE = CLIENT.getDatabase("universe-reset-test");

    private final UniverseStateRepository repository = new UniverseStateRepository(DATABASE);
    private final UniverseResetWatcher watcher = watcher(repository);

    private static UniverseResetWatcher watcher(UniverseStateRepository repository) {
        URI status = URI.create(AUTH.introspectionUrl().replace("/introspect", "/status"));
        return new UniverseResetWatcher(new AuthStatusClient(status, new ObjectMapper()), repository);
    }

    @BeforeEach
    void emptyDatabase() {
        DATABASE.drop();
    }

    @AfterAll
    static void close() {
        CLIENT.close();
        AUTH.close();
    }

    @Test
    void aLaterDateEmptiesEveryDataCollectionOnceAndStoresIt() {
        repository.save(Instant.parse(STORED));
        fill("prices", "history");
        DATABASE.getCollection("prices").createIndex(Indexes.ascending("symbol"));
        AUTH.resetDate(LATER);

        watcher.poll();

        assertThat(count("prices")).isZero();
        assertThat(count("history")).isZero();
        assertThat(repository.resetDate()).contains(Instant.parse(LATER));
        assertThat(DATABASE.getCollection("prices").listIndexes().into(new ArrayList<>())).hasSize(2);

        fill("prices");
        watcher.poll();

        assertThat(count("prices")).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "200 | {\"resetDate\":\"2026-12-20T00:00:00Z\"}",
            "200 | {\"resetDate\":\"2026-12-20\"}",
            "200 | {\"resetDate\":\"2026-12-13\"}",
            "200 | {}",
            "200 | {\"resetDate\":\"\"}",
            "200 | {\"resetDate\":\"next week\"}",
            "200 | not json",
            "503 | {\"resetDate\":\"2026-12-27\"}",
    })
    void theSameAnOlderAnAbsentOrAnUnreadableDateEmptiesNothing(int status, String body) {
        repository.save(Instant.parse(STORED));
        fill("prices");
        AUTH.answer(status, body);

        watcher.poll();
        // A restart: a new watcher on the same database decides the same.
        watcher(repository).poll();

        assertThat(count("prices")).isEqualTo(1);
        assertThat(repository.resetDate()).contains(Instant.parse(STORED));
    }

    @Test
    void withNoStoredDateTheDataIsEmptiedAndTheDateStored() {
        fill("prices");
        AUTH.resetDate("2026-12-27");

        watcher.poll();

        assertThat(count("prices")).isZero();
        assertThat(repository.resetDate()).contains(Instant.parse(LATER));
    }

    /** The request's own timeout ends with the headers; a poll that hangs would be the last one. */
    @Test
    void aStatusBodyThatStallsIsGivenUpOnAndTheNextPollWorks() {
        repository.save(Instant.parse(STORED));
        fill("prices");
        AUTH.stall();

        assertTimeoutPreemptively(Duration.ofSeconds(10), watcher::poll);
        assertThat(count("prices")).isEqualTo(1);

        AUTH.resetDate(LATER);
        watcher.poll();

        assertThat(count("prices")).isZero();
        assertThat(repository.resetDate()).contains(Instant.parse(LATER));
    }

    @Test
    void anOversizedStatusAnswerEmptiesNothing() {
        repository.save(Instant.parse(STORED));
        fill("prices");
        AUTH.answer(200, "{\"resetDate\":\"2026-12-27\",\"padding\":\"" + "x".repeat(70_000) + "\"}");

        watcher.poll();

        assertThat(count("prices")).isEqualTo(1);
    }

    @Test
    void whenStoringTheDateFailsTheNextPollEmptiesAgainAndStoresIt() {
        repository.save(Instant.parse(STORED));
        fill("prices");
        UniverseStateRepository failingOnce = spy(repository);
        doThrow(new IllegalStateException("write failed")).doCallRealMethod().when(failingOnce).save(any());
        UniverseResetWatcher unlucky = watcher(failingOnce);
        AUTH.resetDate(LATER);

        assertThatCode(unlucky::poll).doesNotThrowAnyException();
        assertThat(count("prices")).isZero();
        assertThat(repository.resetDate()).contains(Instant.parse(STORED));

        fill("prices");
        unlucky.poll();

        assertThat(count("prices")).isZero();
        assertThat(repository.resetDate()).contains(Instant.parse(LATER));
    }

    @Test
    void whileTheStoreIsDownNothingIsThrownAndTheNextPollEmpties() {
        try (GenericContainer<?> mongo = TestEnvironment.newMongo()) {
            mongo.start();
            try (MongoClient client = MongoClients.create(MongoSettings.from(null, TestEnvironment.uri(mongo)))) {
                MongoDatabase database = client.getDatabase("universe-reset-test");
                UniverseStateRepository store = new UniverseStateRepository(database);
                UniverseResetWatcher onThatStore = watcher(store);
                store.save(Instant.parse(STORED));
                database.getCollection("prices").insertOne(new Document("symbol", "FUEL"));
                AUTH.resetDate(LATER);

                mongo.getDockerClient().pauseContainerCmd(mongo.getContainerId()).exec();
                assertThatCode(onThatStore::poll).doesNotThrowAnyException();
                mongo.getDockerClient().unpauseContainerCmd(mongo.getContainerId()).exec();
                onThatStore.poll();

                assertThat(database.getCollection("prices").countDocuments()).isZero();
                assertThat(store.resetDate()).contains(Instant.parse(LATER));
            }
        }
    }

    private static void fill(String... collections) {
        for (String collection : collections) {
            DATABASE.getCollection(collection).insertOne(new Document("symbol", "FUEL"));
        }
    }

    private static long count(String collection) {
        return DATABASE.getCollection(collection).countDocuments();
    }
}
