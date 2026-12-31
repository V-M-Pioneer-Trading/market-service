package de.vnm.market.api;

import com.mongodb.client.MongoDatabase;
import de.vnm.market.introspection.TestCenter;
import de.vnm.market.model.Market;
import de.vnm.market.model.MarketTradeGood;
import de.vnm.market.repository.MarketRepository;
import de.vnm.market.repository.UniverseStateRepository;
import de.vnm.market.support.StubGateway;
import de.vnm.market.support.TestEnvironment;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Price history: written with the current price, read by the two public routes. */
@SpringBootTest
@AutoConfigureMockMvc
class PriceHistoryTest {

    private static final StubGateway GATEWAY = StubGateway.start();
    private static final String SYSTEM = "X1-AA1";
    private static final String SYMBOL = "X1-AA1-B2";
    private static final String OTHER = "X1-AA1-C3";
    private static final String ONE = "/api/market/v1/waypoints/" + SYMBOL + "/goods/FUEL/history";
    private static final String ALL = "/api/market/v1/systems/" + SYSTEM + "/goods/FUEL/history";
    private static final Instant T0 = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(3600);

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry registry) {
        TestEnvironment.register(registry);
        registry.add("ST_GATEWAY_URL", GATEWAY::url);
    }

    @AfterAll
    static void close() {
        GATEWAY.close();
    }

    @Autowired MockMvc mvc;
    @Autowired MongoDatabase database;
    @Autowired MarketRepository markets;
    @Autowired UniverseStateRepository universe;

    @BeforeEach
    void clean() {
        GATEWAY.reset();
        for (String collection : List.of("markets", "price_history", "universe_state")) {
            database.getCollection(collection).deleteMany(new Document());
        }
    }

    @Test
    void readingAMarketTwiceWithUnchangedPricesAddsNoPointAndMovesLastSeen() throws Exception {
        save(SYMBOL, 0, 72);
        save(SYMBOL, 60, 72);

        mvc.perform(get(ONE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.waypointSymbol").value(SYMBOL))
                .andExpect(jsonPath("$.goodSymbol").value("FUEL"))
                .andExpect(jsonPath("$.points.length()").value(1))
                .andExpect(jsonPath("$.points[0].at").value(T0.toString()))
                .andExpect(jsonPath("$.points[0].purchasePrice").value(72))
                .andExpect(jsonPath("$.points[0].sellPrice").value(68))
                .andExpect(jsonPath("$.lastSeenAt").value(T0.plusSeconds(60).toString()))
                .andExpect(jsonPath("$.truncated").value(false));
    }

    @Test
    void theHistoryIsInTimeOrderAndEndsAtTheStoredPrice() throws Exception {
        save(SYMBOL, 0, 72);
        save(SYMBOL, 60, 90);
        save(SYMBOL, 120, 72);

        mvc.perform(get(ONE))
                .andExpect(jsonPath("$.points[*].purchasePrice").value(org.hamcrest.Matchers.contains(72, 90, 72)))
                .andExpect(jsonPath("$.points[2].at").value(T0.plusSeconds(120).toString()));
    }

    @Test
    void theLiveReadWritesThePointToo() throws Exception {
        GATEWAY.market(SYMBOL, "[{\"symbol\":\"FUEL\",\"type\":\"EXPORT\",\"tradeVolume\":180,"
                + "\"purchasePrice\":99,\"sellPrice\":68}]");

        mvc.perform(get("/api/market/v1/waypoints/" + SYMBOL + "/market")
                .header("Authorization", TestCenter.OPERATOR_BEARER)).andExpect(status().isOk());

        mvc.perform(get(ONE)).andExpect(jsonPath("$.points[0].purchasePrice").value(99));
    }

    @Test
    void aReadWithoutPricesAddsNothingAndEndsNothing() throws Exception {
        save(SYMBOL, 0, 72);
        markets.save(SYSTEM, market(SYMBOL, 60, null), T0.plusSeconds(60));

        mvc.perform(get(ONE))
                .andExpect(jsonPath("$.points.length()").value(1))
                .andExpect(jsonPath("$.lastSeenAt").value(T0.toString()));
    }

    /** A live read that waited for the lock while a newer copy was stored, and the copy itself. */
    @Test
    void anOlderReadThatLosesAddsNoPointAndLeavesTheNewerPrice() throws Exception {
        save(SYMBOL, 60, 90);
        save(SYMBOL, 0, 72);
        assertThat(markets.copy(SYSTEM, market(SYMBOL, 30, 50))).isFalse();

        mvc.perform(get(ONE))
                .andExpect(jsonPath("$.points.length()").value(1))
                .andExpect(jsonPath("$.points[0].purchasePrice").value(90));
        assertThat(markets.find(SYMBOL).orElseThrow().market().tradeGoods().get(0).purchasePrice()).isEqualTo(90);
    }

    /** Both writes or neither, whichever of the two fails. */
    @ParameterizedTest
    @ValueSource(strings = {"markets", "price_history"})
    void aFailureBetweenTheTwoWritesLeavesNeither(String refusing) throws Exception {
        save(SYMBOL, 0, 72);
        database.runCommand(new Document("collMod", refusing)
                .append("validator", new Document("nothing", new Document("$exists", true))));
        try {
            assertThatThrownBy(() -> save(SYMBOL, 60, 90)).isInstanceOf(com.mongodb.MongoException.class);
        } finally {
            database.runCommand(new Document("collMod", refusing).append("validator", new Document()));
        }

        mvc.perform(get(ONE)).andExpect(jsonPath("$.points.length()").value(1));
        assertThat(markets.find(SYMBOL).orElseThrow().market().tradeGoods().get(0).purchasePrice()).isEqualTo(72);
    }

    /** The database as it is at the deploy, or after a time on the older image. */
    @Test
    void aPriceStoredWithoutHistoryGetsItsPointWithTheNextReadEvenIfUnchanged() throws Exception {
        database.getCollection("markets").insertOne(new Document("_id", SYMBOL).append("system", SYSTEM)
                .append("readAt", Date.from(T0)).append("checkedAt", Date.from(T0))
                .append("imports", List.of()).append("exports", List.of("FUEL")).append("exchange", List.of())
                .append("goods", List.of(new Document("symbol", "FUEL").append("type", "EXPORT")
                        .append("tradeVolume", 180).append("purchasePrice", 72).append("sellPrice", 68))));

        save(SYMBOL, 60, 72);
        save(SYMBOL, 120, 72);

        mvc.perform(get(ONE))
                .andExpect(jsonPath("$.points.length()").value(1))
                .andExpect(jsonPath("$.points[0].at").value(T0.plusSeconds(60).toString()));
    }

    @Test
    void aGoodNoLongerListedKeepsItsPointsAndHasNoLastSeen() throws Exception {
        save(SYMBOL, 0, 72);
        markets.save(SYSTEM, new Market(SYMBOL, T0.plusSeconds(60), List.of(), List.of(), List.of(),
                List.of(new MarketTradeGood("IRON", "IMPORT", 10, null, null, 5, 4))), T0.plusSeconds(60));

        mvc.perform(get(ONE))
                .andExpect(jsonPath("$.points.length()").value(1))
                .andExpect(jsonPath("$.lastSeenAt").doesNotExist());
    }

    @Test
    void aResetEmptiesTheHistoryAndASaveThatRacedItWritesNoPoint() throws Exception {
        universe.resetTo(Instant.parse("2026-12-20T00:00:00Z"));
        Optional<Instant> before = universe.resetDate();
        save(SYMBOL, 0, 72);

        universe.resetTo(Instant.parse("2026-12-27T00:00:00Z"));
        universe.unlessReset(before, () -> save(SYMBOL, 60, 90));

        mvc.perform(get(ONE)).andExpect(jsonPath("$.points").isEmpty());
        assertThat(database.getCollection("price_history").countDocuments()).isZero();
    }

    @Test
    void theSystemReadGivesEachMarketItsPointsAndThePriceInForceAtTheStart() throws Exception {
        save(SYMBOL, 0, 70);
        save(SYMBOL, 10, 72);
        save(SYMBOL, 200, 90);
        save(OTHER, 20, 40);
        markets.save("X1-ZZ9", market("X1-ZZ9-B2", 200, 1), T0.plusSeconds(200));
        String window = "?from=" + T0.plusSeconds(100) + "&to=" + T0.plusSeconds(300);

        mvc.perform(get(ALL + window))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.systemSymbol").value(SYSTEM))
                .andExpect(jsonPath("$.goodSymbol").value("FUEL"))
                .andExpect(jsonPath("$.from").value(T0.plusSeconds(100).toString()))
                .andExpect(jsonPath("$.to").value(T0.plusSeconds(300).toString()))
                .andExpect(jsonPath("$.truncated").value(false))
                .andExpect(jsonPath("$.markets.length()").value(2))
                .andExpect(jsonPath("$.markets[0].waypointSymbol").value(SYMBOL))
                .andExpect(jsonPath("$.markets[0].points[*].purchasePrice")
                        .value(org.hamcrest.Matchers.contains(72, 90)))
                .andExpect(jsonPath("$.markets[0].lastSeenAt").value(T0.plusSeconds(200).toString()))
                .andExpect(jsonPath("$.markets[1].waypointSymbol").value(OTHER))
                .andExpect(jsonPath("$.markets[1].points[0].purchasePrice").value(40));
        // A window that ends before anything was read, and the default one (the last 24 hours).
        mvc.perform(get(ALL + "?to=" + T0.minusSeconds(1))).andExpect(jsonPath("$.markets").isEmpty());
        mvc.perform(get(ALL)).andExpect(jsonPath("$.markets[0].points.length()").value(3));
        assertThat(GATEWAY.received()).isEmpty();
    }

    @Test
    void bothReadsKeepTheNewestPointsUpToTheirLimit() throws Exception {
        List<Document> points = new ArrayList<>();
        for (int i = 0; i < 2100; i++) {
            points.add(new Document("system", SYSTEM).append("market", SYMBOL).append("good", "FUEL")
                    .append("at", Date.from(T0.plusSeconds(i))).append("purchasePrice", i).append("sellPrice", 1));
        }
        database.getCollection("price_history").insertMany(points);

        mvc.perform(get(ONE))
                .andExpect(jsonPath("$.truncated").value(true))
                .andExpect(jsonPath("$.points.length()").value(1000))
                .andExpect(jsonPath("$.points[0].purchasePrice").value(1100))
                .andExpect(jsonPath("$.points[999].purchasePrice").value(2099));
        mvc.perform(get(ALL + "?from=" + T0))
                .andExpect(jsonPath("$.truncated").value(true))
                .andExpect(jsonPath("$.markets[0].points.length()").value(2001))
                .andExpect(jsonPath("$.markets[0].points[0].purchasePrice").value(99));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/market/v1/waypoints/nodash/goods/FUEL/history",
        "/api/market/v1/waypoints/X1-AA1-B2/goods/$ne/history",
        "/api/market/v1/waypoints/X1-AA1-B2/goods/fuel.*/history",
        "/api/market/v1/systems/X1-AA1/goods/a b/history",
        "/api/market/v1/systems/X1-AA1/goods/FUEL/history?from=yesterday",
        "/api/market/v1/systems/X1-AA1/goods/FUEL/history?to=+1000000000-01-01T00:00:00Z",
        "/api/market/v1/systems/X1-AA1/goods/FUEL/history?from=2026-12-02T00:00:00Z&to=2026-12-01T00:00:00Z"})
    void aMalformedSymbolOrWindowIs400(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isBadRequest());
    }

    @Test
    void everyReadHasItsIndexAndAResetKeepsIt() {
        save(SYMBOL, 0, 72);
        universe.resetTo(Instant.parse("2027-01-03T00:00:00Z"));

        assertThat(database.getCollection("price_history").listIndexes())
                .extracting(index -> index.get("key", Document.class).toJson())
                .contains("{\"market\": 1, \"good\": 1, \"at\": 1}", "{\"system\": 1, \"good\": 1, \"at\": 1}");
    }

    @Test
    void aChangedSellPriceAloneAddsAPointForThatGoodOnly() throws Exception {
        markets.save(SYSTEM, twoGoods(0, 68), T0);
        markets.save(SYSTEM, twoGoods(60, 71), T0.plusSeconds(60));

        mvc.perform(get(ONE))
                .andExpect(jsonPath("$.points[*].sellPrice").value(org.hamcrest.Matchers.contains(68, 71)));
        mvc.perform(get(ONE.replace("FUEL", "IRON"))).andExpect(jsonPath("$.points.length()").value(1));
    }

    /** The cap is over all markets: one whose points all fell off must not end on an old price, or vanish. */
    @Test
    void aTruncatedSystemHistoryStartsAtItsOldestKeptPointWithEveryMarketsPriceThere() throws Exception {
        String third = "X1-AA1-D4";
        List<Document> points = new ArrayList<>();
        points.add(point(OTHER, -10, 1));
        points.add(point(OTHER, 1, 2));
        points.add(point(third, 2, 3)); // No point before the window.
        for (int i = 0; i < 2000; i++) {
            points.add(point(SYMBOL, 10 + i, i));
        }
        database.getCollection("price_history").insertMany(points);

        mvc.perform(get(ALL + "?from=" + T0 + "&to=" + T0.plusSeconds(3000)))
                .andExpect(jsonPath("$.truncated").value(true))
                .andExpect(jsonPath("$.from").value(T0.plusSeconds(10).toString()))
                .andExpect(jsonPath("$.markets.length()").value(3))
                .andExpect(jsonPath("$.markets[0].points.length()").value(2000))
                .andExpect(jsonPath("$.markets[1].points[*].purchasePrice").value(org.hamcrest.Matchers.contains(2)))
                .andExpect(jsonPath("$.markets[2].points[*].purchasePrice").value(org.hamcrest.Matchers.contains(3)));
    }

    /** A clock that ran ahead and was set back must not keep a market at its old price. */
    @Test
    void aStoredReadTimeInTheFutureIsReplacedByTheNextReadAndItsPointsGo() throws Exception {
        save(SYMBOL, 0, 70);
        save(SYMBOL, 86_400, 72);
        GATEWAY.market(SYMBOL, "[{\"symbol\":\"FUEL\",\"type\":\"EXPORT\",\"tradeVolume\":180,"
                + "\"purchasePrice\":99,\"sellPrice\":68}]");

        // Unforced: a row checked in the future is not fresh.
        mvc.perform(get("/api/market/v1/waypoints/" + SYMBOL + "/market")
                .header("Authorization", TestCenter.OPERATOR_BEARER)).andExpect(status().isOk());

        assertThat(GATEWAY.received()).hasSize(1);
        assertThat(markets.find(SYMBOL).orElseThrow().market().tradeGoods().get(0).purchasePrice()).isEqualTo(99);
        mvc.perform(get(ONE))
                .andExpect(jsonPath("$.points[*].purchasePrice").value(org.hamcrest.Matchers.contains(70, 99)));
    }

    /** A point the wrong clock wrote less than the tolerance ahead must not sort after the new price. */
    @Test
    void afterAClockThatRanAheadTheLastPointIsTheStoredPrice() {
        save(SYMBOL, 86_400, 72);
        database.getCollection("price_history").insertOne(point(SYMBOL, 0, 60)
                .append("at", Date.from(Instant.now().plusSeconds(30))));
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        markets.save(SYSTEM, new Market(SYMBOL, now, List.of(), List.of(), List.of(),
                market(SYMBOL, 0, 80).tradeGoods()), now);

        assertThat(database.getCollection("price_history").find().sort(new Document("at", -1)).first()
                .getInteger("purchasePrice")).isEqualTo(80);
    }

    @Test
    void aCopyReplacesAStoredReadTimeInTheFuture() {
        save(SYMBOL, 86_400, 72);

        assertThat(markets.copy(SYSTEM, market(SYMBOL, 0, 80))).isTrue();
        assertThat(markets.find(SYMBOL).orElseThrow().market().tradeGoods().get(0).purchasePrice()).isEqualTo(80);
    }

    @Test
    void anOlderCopiedRowOverAFutureReadTimeKeepsTheRealPointsAfterIt() {
        save(SYMBOL, 86_400, 72);
        database.getCollection("price_history").insertOne(point(SYMBOL, 100, 65));

        assertThat(markets.copy(SYSTEM, market(SYMBOL, 0, 80))).isTrue();

        assertThat(database.getCollection("price_history").find().sort(new Document("at", 1))
                .map(point -> point.getInteger("purchasePrice")).into(new ArrayList<>())).containsExactly(80, 65);
    }

    @Test
    void aPointAlreadyAtTheNewReadTimeIsReplacedNotDoubled() {
        save(SYMBOL, 86_400, 72);
        database.getCollection("price_history").insertOne(point(SYMBOL, 100, 65));
        Market read = market(SYMBOL, 100, 80);

        markets.save(SYSTEM, read, read.readAt());

        assertThat(database.getCollection("price_history").find()
                .map(point -> point.getInteger("purchasePrice")).into(new ArrayList<>())).containsExactly(80);
    }

    @Test
    void aCopyReadInTheFutureIsNotTakenAndAFewSecondsAheadIs() {
        assertThat(markets.copy(SYSTEM, market(SYMBOL, 86_400, 50))).isFalse();
        assertThat(markets.find(SYMBOL)).isEmpty();
        assertThat(markets.copy(SYSTEM, market(SYMBOL, 3_630, 50))).isTrue();
    }

    private static Market twoGoods(int secondsAfter, int fuelSellPrice) {
        return new Market(SYMBOL, T0.plusSeconds(secondsAfter), List.of(), List.of(), List.of(), List.of(
                new MarketTradeGood("FUEL", "EXPORT", 180, null, null, 72, fuelSellPrice),
                new MarketTradeGood("IRON", "IMPORT", 10, null, null, 5, 4)));
    }

    private static Document point(String waypoint, int secondsAfter, int purchasePrice) {
        return new Document("system", SYSTEM).append("market", waypoint).append("good", "FUEL")
                .append("at", Date.from(T0.plusSeconds(secondsAfter)))
                .append("purchasePrice", purchasePrice).append("sellPrice", 1);
    }

    private void save(String symbol, int secondsAfter, int purchasePrice) {
        Market market = market(symbol, secondsAfter, purchasePrice);
        markets.save(SYSTEM, market, market.readAt());
    }

    private static Market market(String symbol, int secondsAfter, Integer purchasePrice) {
        return new Market(symbol, T0.plusSeconds(secondsAfter), List.of(), List.of(), List.of(),
                purchasePrice == null ? null
                        : List.of(new MarketTradeGood("FUEL", "EXPORT", 180, "HIGH", null, purchasePrice, 68)));
    }
}
