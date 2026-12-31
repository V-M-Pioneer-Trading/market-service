package de.vnm.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoDatabase;
import de.vnm.market.client.WaypointClient;
import de.vnm.market.model.Market;
import de.vnm.market.repository.MarketRepository;
import de.vnm.market.repository.UniverseStateRepository;
import de.vnm.market.repository.WaypointRepository;
import de.vnm.market.support.StubNavigation;
import de.vnm.market.support.TestEnvironment;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** Waypoint coordinates from navigation-service's stored listing, against a stub of it. */
@SpringBootTest
class WaypointCoordinatesTest {

    private static final StubNavigation NAVIGATION = StubNavigation.start();
    private static final String SYSTEM = "X1-AA1";
    private static final String B2 = "X1-AA1-B2";
    private static final String C3 = "X1-AA1-C3";
    private static final String LISTING = "/systems/" + SYSTEM + "/waypoints";

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry registry) {
        TestEnvironment.register(registry);
    }

    @AfterAll
    static void close() {
        NAVIGATION.close();
    }

    @Autowired MongoDatabase database;
    @Autowired MarketRepository markets;
    @Autowired UniverseStateRepository universe;
    @Autowired WaypointRepository waypoints;
    @Autowired ObjectMapper mapper;

    private WaypointCoordinates coordinates;

    @BeforeEach
    void clean() {
        NAVIGATION.reset();
        for (String collection : List.of("markets", "price_history", "opportunities", "waypoints",
                "universe_state")) {
            database.getCollection(collection).deleteMany(new Document());
        }
        universe.save(Instant.parse("2026-12-27T00:00:00Z"));
        coordinates = new WaypointCoordinates(new WaypointClient(NAVIGATION.url(), mapper), waypoints, markets,
                universe);
    }

    @Test
    void aSystemIsAskedOnceWithoutACredential() {
        save(B2);
        listing(waypoint(B2, 3, -4), waypoint(C3, 0, 0));
        assertThat(NAVIGATION.received()).isEmpty(); // A price save asks nothing.

        coordinates.pass();
        coordinates.pass();

        assertThat(NAVIGATION.received()).containsExactly(new StubNavigation.Received("GET", LISTING, null));
        assertThat(distance()).isEqualTo(5.0);
    }

    @Test
    void itIsAskedAgainWhileAMarketHasNoCoordinates() {
        save(B2);
        coordinates.pass(); // 401: not stored there.
        listing(waypoint(C3, 0, 0), "{\"symbol\":\"" + B2 + "\"}"); // No x, y: not zero.
        coordinates.pass();
        assertThat(waypoints.inSystem(SYSTEM)).containsOnlyKeys(C3);

        listing(waypoint(B2, 3, 4), waypoint(C3, 0, 0));
        coordinates.pass();
        coordinates.pass();

        assertThat(NAVIGATION.received()).hasSize(3);
        assertThat(distance()).isEqualTo(5.0);
    }

    @Test
    void anUnreadableAnswerIsNoFailure() {
        save(B2);
        NAVIGATION.answer(LISTING, 200, null, "not json");
        coordinates.pass();

        assertThat(database.getCollection("waypoints").countDocuments()).isZero();
    }

    @Test
    void aResetDuringTheCallKeepsTheOldAnswerOut() {
        save(B2);
        listing(waypoint(B2, 3, 4));
        NAVIGATION.onRequest(path -> universe.resetTo(Instant.parse("2027-01-03T00:00:00Z")));

        coordinates.pass();

        assertThat(database.getCollection("waypoints").countDocuments()).isZero();
    }

    @Test
    void aSlowNavigationServiceDelaysNoSave() {
        save(B2);
        AtomicBoolean saved = new AtomicBoolean();
        NAVIGATION.onRequest(path -> {
            // Saved on another thread while the listing is still unanswered.
            CompletableFuture.runAsync(() -> universe.unlessReset(universe.resetDate(), () -> save(C3)))
                    .orTimeout(3, TimeUnit.SECONDS).join();
            saved.set(true);
        });

        coordinates.pass();

        assertThat(saved).isTrue();
    }

    private double distance() {
        return waypoints.inSystem(SYSTEM).get(B2).distanceTo(waypoints.inSystem(SYSTEM).get(C3));
    }

    private void listing(String... waypoints) {
        NAVIGATION.answer(LISTING, 200, null, "{\"data\":[" + String.join(",", waypoints) + "]}");
    }

    private static String waypoint(String symbol, int x, int y) {
        return "{\"symbol\":\"" + symbol + "\",\"x\":" + x + ",\"y\":" + y + "}";
    }

    private void save(String symbol) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        markets.save(SYSTEM, new Market(symbol, now, List.of(), List.of(), List.of(), null), now);
    }
}
