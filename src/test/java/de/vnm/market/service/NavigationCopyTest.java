package de.vnm.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import de.vnm.market.client.NavigationClient;
import de.vnm.market.model.Market;
import de.vnm.market.repository.MarketRepository;
import de.vnm.market.repository.UniverseStateRepository;
import de.vnm.market.support.StubNavigation;
import de.vnm.market.support.TestEnvironment;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** The copy of navigation-service's stored markets, against a stub of it and a real MongoDB. */
@SpringBootTest
class NavigationCopyTest {

    private static final StubNavigation NAVIGATION = StubNavigation.start();
    private static final String SYSTEM = "X1-AA1";
    private static final String B2 = "X1-AA1-B2";
    private static final String C3 = "X1-AA1-C3";
    private static final Instant NOON = Instant.parse("2026-12-30T12:00:00Z");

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
    @Autowired ObjectMapper mapper;

    private NavigationCopy copy;

    @BeforeEach
    void clean() {
        NAVIGATION.reset();
        database.getCollection("markets").deleteMany(new Document());
        database.getCollection("universe_state").deleteMany(new Document());
        universe.save(Instant.parse("2026-12-27T00:00:00Z"));
        emptiedAt(NOON.minus(1, ChronoUnit.DAYS));
        copy = new NavigationCopy(new NavigationClient(NAVIGATION.url(), mapper), markets, universe);
        NAVIGATION.systems(SYSTEM);
        NAVIGATION.waypoints(SYSTEM, List.of(B2), List.of());
    }

    @Test
    void aPassTakesEveryStoredMarketOneRequestAtATimeWithoutACredential() {
        List<String> marketplaces = IntStream.range(0, 27).mapToObj(i -> SYSTEM + "-M" + i).toList();
        NAVIGATION.waypoints(SYSTEM, marketplaces,
                IntStream.range(0, 64).mapToObj(i -> SYSTEM + "-W" + i).toList());
        marketplaces.forEach(symbol -> NAVIGATION.market(symbol, NOON.toString(), 72));

        copy.pass();

        assertThat(markets.inSystem(SYSTEM)).hasSize(27)
                .allSatisfy(market -> assertThat(market.readAt()).isEqualTo(NOON));
        List<String> expected = new ArrayList<>(List.of("/systems", "/systems/" + SYSTEM + "/waypoints"));
        marketplaces.forEach(symbol -> expected.add(StubNavigation.marketPath(symbol)));
        assertThat(NAVIGATION.received()).extracting(StubNavigation.Received::pathAndQuery)
                .containsExactlyElementsOf(expected);
        assertThat(NAVIGATION.received()).allSatisfy(request -> {
            assertThat(request.method()).isEqualTo("GET");
            assertThat(request.authorization()).isNull();
        });
        assertThat(NAVIGATION.mostInFlight()).isEqualTo(1);
    }

    @Test
    void aSystemThatIsNotChartedIsNotListed() {
        NAVIGATION.answer("/systems", 200, null, "{\"data\":[{\"symbol\":\"X1-ZZ9\",\"charted\":false}]}");

        copy.pass();

        assertThat(NAVIGATION.received()).hasSize(1);
    }

    @Test
    void theNewerReadWins() {
        NAVIGATION.market(B2, NOON.toString(), 72);
        copy.pass();

        NAVIGATION.market(B2, NOON.minusSeconds(60).toString(), 1);
        copy.pass();
        assertThat(price(B2)).isEqualTo(72);

        NAVIGATION.market(B2, NOON.toString(), 2);
        copy.pass();
        assertThat(price(B2)).isEqualTo(72);

        NAVIGATION.market(B2, NOON.plusSeconds(60).toString(), 99);
        copy.pass();
        assertThat(price(B2)).isEqualTo(99);
        assertThat(stored(B2).market().readAt()).isEqualTo(NOON.plusSeconds(60));
    }

    @Test
    void anAnswerWithoutPricesNeverReplacesPrices() {
        NAVIGATION.market(B2, NOON.toString(), 72);
        copy.pass();

        NAVIGATION.market(B2, NOON.plusSeconds(60).toString(), null);
        copy.pass();

        assertThat(price(B2)).isEqualTo(72);
        assertThat(stored(B2).market().readAt()).isEqualTo(NOON);
        assertThat(stored(B2).checkedAt()).isEqualTo(NOON);
    }

    /** A read from afar here must not keep out the prices a scout read earlier. */
    @Test
    void olderPricesFillAMarketStoredWithoutThemAndTheLastCheckStays() {
        markets.save(SYSTEM, new Market(B2, NOON.plusSeconds(60), List.of(), List.of(), List.of(), null),
                NOON.plusSeconds(60));
        NAVIGATION.market(B2, NOON.toString(), 72);

        copy.pass();

        assertThat(price(B2)).isEqualTo(72);
        assertThat(stored(B2).market().readAt()).isEqualTo(NOON);
        assertThat(stored(B2).checkedAt()).isEqualTo(NOON.plusSeconds(60));
    }

    @Test
    void aRowReadBeforeTheStoreWasEmptiedIsNotTaken() {
        NAVIGATION.waypoints(SYSTEM, List.of(B2, C3), List.of());
        emptiedAt(NOON);
        NAVIGATION.market(B2, NOON.minusSeconds(1).toString(), 72);
        NAVIGATION.market(C3, NOON.plusSeconds(1).toString(), 72);

        copy.pass();

        assertThat(markets.inSystem(SYSTEM)).extracting(Market::symbol).containsExactly(C3);
    }

    /** Production's state document was written before {@code emptiedAt} was recorded. */
    @Test
    void withNoRecordOfWhenTheStoreWasEmptiedEveryRowIsTaken() {
        database.getCollection("universe_state").updateOne(new Document(), Updates.unset("emptiedAt"));
        NAVIGATION.market(B2, "2020-01-01T00:00:00Z", 72);

        copy.pass();

        assertThat(price(B2)).isEqualTo(72);
    }

    @Test
    void withNoResetDateStoredNothingIsAsked() {
        database.getCollection("universe_state").deleteMany(new Document());

        copy.pass();

        assertThat(NAVIGATION.received()).isEmpty();
    }

    @Test
    void aResetDuringThePassKeepsWhatWasReadOutOfTheStore() {
        NAVIGATION.market(B2, NOON.toString(), 72);
        NAVIGATION.onRequest(path -> {
            if (path.equals(StubNavigation.marketPath(B2))) {
                universe.resetTo(Instant.parse("2027-01-03T00:00:00Z"));
            }
        });

        copy.pass();

        assertThat(markets.inSystem(SYSTEM)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"no header", "bad header", "not stored", "unreadable", "price missing", "server error"})
    void aRowThatCannotBeTakenIsSkippedAndTheOthersAreCopied(String what) {
        NAVIGATION.waypoints(SYSTEM, List.of(B2, C3), List.of());
        NAVIGATION.market(C3, NOON.toString(), 72);
        String path = StubNavigation.marketPath(B2);
        switch (what) {
            case "no header" -> NAVIGATION.market(B2, null, 72);
            case "bad header" -> NAVIGATION.market(B2, "yesterday", 72);
            case "unreadable" -> NAVIGATION.answer(path, 200, NOON.toString(), "<html>");
            case "price missing" -> NAVIGATION.answer(path, 200, NOON.toString(),
                    "{\"tradeGoods\":[{\"symbol\":\"FUEL\"}]}");
            case "server error" -> NAVIGATION.answer(path, 500, null, "boom");
            default -> {
                // Not stored: the stub's 401.
            }
        }

        copy.pass();

        assertThat(markets.inSystem(SYSTEM)).extracting(Market::symbol).containsExactly(C3);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 500})
    void aRefusedListEndsThePassQuietlyAndTheNextOneWorks(int status) {
        NAVIGATION.answer("/systems", status, null, "");
        copy.pass();
        assertThat(NAVIGATION.received()).hasSize(1);

        NAVIGATION.systems(SYSTEM);
        NAVIGATION.market(B2, NOON.toString(), 72);
        copy.pass();

        assertThat(price(B2)).isEqualTo(72);
    }

    @Test
    void anUnansweredRequestEndsThePassAfterFiveSecondsAndTheNextOneWorks() {
        NAVIGATION.waypoints(SYSTEM, List.of(B2, C3), List.of());
        NAVIGATION.market(B2, NOON.toString(), 72);
        NAVIGATION.hang(StubNavigation.marketPath(B2));
        Instant started = Instant.now();

        copy.pass();

        assertThat(Duration.between(started, Instant.now()))
                .isBetween(Duration.ofSeconds(4), Duration.ofSeconds(9));
        assertThat(NAVIGATION.received()).hasSize(3);

        NAVIGATION.hang(null);
        copy.pass();
        assertThat(price(B2)).isEqualTo(72);
    }

    @Test
    void navigationServiceBeingAwayEndsThePassQuietly() {
        NavigationCopy away = new NavigationCopy(new NavigationClient(java.net.URI.create(
                "http://127.0.0.1:" + TestEnvironment.closedPort()), mapper), markets, universe);

        away.pass();

        assertThat(markets.inSystem(SYSTEM)).isEmpty();
    }

    private void emptiedAt(Instant when) {
        database.getCollection("universe_state")
                .updateOne(Filters.eq("universe"), Updates.set("emptiedAt", when.toString()));
    }

    private MarketRepository.Stored stored(String symbol) {
        return markets.find(symbol).orElseThrow();
    }

    private int price(String symbol) {
        return stored(symbol).market().tradeGoods().get(0).purchasePrice();
    }
}
