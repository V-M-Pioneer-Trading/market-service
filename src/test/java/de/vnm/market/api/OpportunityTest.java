package de.vnm.market.api;

import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import de.vnm.market.model.Market;
import de.vnm.market.model.MarketTradeGood;
import de.vnm.market.repository.MarketRepository;
import de.vnm.market.repository.UniverseStateRepository;
import de.vnm.market.support.StubGateway;
import de.vnm.market.support.TestEnvironment;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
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
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Trade opportunities: recomputed with the price, read by the public route. */
@SpringBootTest
@AutoConfigureMockMvc
class OpportunityTest {

    private static final StubGateway GATEWAY = StubGateway.start();
    private static final String SYSTEM = "X1-AA1";
    private static final String B2 = "X1-AA1-B2";
    private static final String C3 = "X1-AA1-C3";
    private static final String D4 = "X1-AA1-D4";
    private static final String ROUTE = "/api/market/v1/systems/" + SYSTEM + "/opportunities";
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
        for (String collection : List.of("markets", "price_history", "opportunities", "waypoints",
                "universe_state")) {
            database.getCollection(collection).deleteMany(new Document());
        }
    }

    @Test
    void aGoodIsBoughtWhereItIsSoldToAShipAndSoldWhereItIsBought() throws Exception {
        save(B2, 0, good("FUEL", "EXPORT", 180, 10, 8));
        save(C3, 60, good("FUEL", "IMPORT", 60, 33, 30));

        mvc.perform(get(ROUTE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.systemSymbol").value(SYSTEM))
                .andExpect(jsonPath("$.truncated").value(false))
                .andExpect(jsonPath("$.opportunities.length()").value(1))
                .andExpect(jsonPath("$.opportunities[0].good").value("FUEL"))
                .andExpect(jsonPath("$.opportunities[0].buyWaypointSymbol").value(B2))
                .andExpect(jsonPath("$.opportunities[0].sellWaypointSymbol").value(C3))
                .andExpect(jsonPath("$.opportunities[0].purchasePrice").value(10))
                .andExpect(jsonPath("$.opportunities[0].sellPrice").value(30))
                .andExpect(jsonPath("$.opportunities[0].difference").value(20))
                .andExpect(jsonPath("$.opportunities[0].buyTradeVolume").value(180))
                .andExpect(jsonPath("$.opportunities[0].sellTradeVolume").value(60))
                .andExpect(jsonPath("$.opportunities[0].buyReadAt").value(T0.toString()))
                .andExpect(jsonPath("$.opportunities[0].sellReadAt").value(T0.plusSeconds(60).toString()))
                .andExpect(jsonPath("$.opportunities[0].distance").doesNotExist());
        assertThat(GATEWAY.received()).isEmpty();
    }

    /** B2 only buys and C3 only sells, though each price would pay the other way round; D4 with itself too. */
    @Test
    void noRowGoesAgainstAMarketsTradeTypeOrStaysWithinOneMarket() throws Exception {
        save(B2, 0, good("FUEL", "IMPORT", 1, 1, 100));
        save(C3, 0, good("FUEL", "EXPORT", 1, 1, 100));
        save(D4, 0, good("FUEL", "EXCHANGE", 1, 50, 60));

        mvc.perform(get(ROUTE))
                .andExpect(jsonPath("$.opportunities[*].buyWaypointSymbol").value(contains(C3, C3, D4)))
                .andExpect(jsonPath("$.opportunities[*].sellWaypointSymbol").value(contains(B2, D4, B2)))
                .andExpect(jsonPath("$.opportunities[*].difference").value(contains(99, 59, 50)));
        assertThat(rows()).isEqualTo(3);
    }

    @Test
    void aDifferenceNoLongerAboveZeroAndAGoodNoLongerTradedTakeTheirRows() throws Exception {
        save(B2, 0, good("FUEL", "EXPORT", 1, 10, 8), good("IRON", "EXPORT", 1, 5, 4));
        save(C3, 0, good("FUEL", "IMPORT", 1, 33, 30), good("IRON", "IMPORT", 1, 12, 9));
        assertThat(rows()).isEqualTo(2);

        save(C3, 60, good("FUEL", "IMPORT", 1, 12, 10), good("IRON", "IMPORT", 1, 12, 9));
        assertThat(rows()).isEqualTo(1); // FUEL: 10 - 10 is nothing.

        save(B2, 120, good("FUEL", "EXPORT", 1, 10, 8));
        assertThat(rows()).isZero();
    }

    @Test
    void onlyThePairsOfTheMarketJustStoredAreWritten() {
        save(B2, 0, good("FUEL", "EXPORT", 1, 10, 8));
        save(C3, 0, good("FUEL", "IMPORT", 1, 33, 30));
        save(D4, 0, good("FUEL", "IMPORT", 1, 33, 30));
        database.getCollection("opportunities").updateOne(Filters.eq("sellAt", C3),
                new Document("$set", new Document("marker", true)));

        save(D4, 60, good("FUEL", "IMPORT", 1, 43, 40));

        assertThat(database.getCollection("opportunities").countDocuments(Filters.exists("marker"))).isOne();
        assertThat(database.getCollection("opportunities").find(Filters.eq("sellAt", D4)).first()
                .getInteger("difference")).isEqualTo(30);
    }

    @Test
    void unchangedPricesWriteNoRowAndTheAgesStillFollow() throws Exception {
        save(B2, 0, good("FUEL", "EXPORT", 1, 10, 8));
        save(C3, 0, good("FUEL", "IMPORT", 1, 33, 30));
        database.runCommand(new Document("profile", 2));
        try {
            save(C3, 60, good("FUEL", "IMPORT", 1, 33, 30));
        } finally {
            database.runCommand(new Document("profile", 0));
        }

        assertThat(database.getCollection("system.profile").countDocuments(Filters.and(
                Filters.eq("ns", database.getName() + ".opportunities"),
                Filters.in("op", "insert", "update", "remove")))).isZero();
        mvc.perform(get(ROUTE))
                .andExpect(jsonPath("$.opportunities[0].buyReadAt").value(T0.toString()))
                .andExpect(jsonPath("$.opportunities[0].sellReadAt").value(T0.plusSeconds(60).toString()));
    }

    @Test
    void anAnswerWithoutPricesKeepsTheRowsAndTheirAges() throws Exception {
        save(B2, 0, good("FUEL", "EXPORT", 1, 10, 8));
        save(C3, 0, good("FUEL", "IMPORT", 1, 33, 30));
        save(C3, 60);

        mvc.perform(get(ROUTE)).andExpect(jsonPath("$.opportunities[0].sellReadAt").value(T0.toString()));
    }

    @Test
    void aGoodListedTwiceDoesNotStopThePriceFromBeingStored() {
        save(B2, 0, good("FUEL", "EXPORT", 1, 10, 8), good("FUEL", "EXPORT", 1, 11, 8));
        save(C3, 0, good("FUEL", "IMPORT", 1, 33, 30), good("FUEL", "IMPORT", 1, 33, 31));

        assertThat(markets.find(C3)).isPresent();
        assertThat(rows()).isOne();
    }

    /** Price, history and opportunities are one transaction. */
    @Test
    void aRefusedRowLeavesThePriceAsItWas() {
        save(B2, 0, good("FUEL", "EXPORT", 1, 10, 8));
        save(C3, 0, good("FUEL", "IMPORT", 1, 33, 30));
        database.runCommand(new Document("collMod", "opportunities")
                .append("validator", new Document("nothing", new Document("$exists", true))));
        try {
            assertThatThrownBy(() -> save(C3, 60, good("FUEL", "IMPORT", 1, 43, 40)))
                    .isInstanceOf(com.mongodb.MongoException.class);
        } finally {
            database.runCommand(new Document("collMod", "opportunities").append("validator", new Document()));
        }

        assertThat(markets.find(C3).orElseThrow().market().tradeGoods().get(0).sellPrice()).isEqualTo(30);
    }

    @Test
    void theReadIsOneSystemsBestFirstUpToTheLimit() throws Exception {
        save(B2, 0, good("FUEL", "EXPORT", 1, 10, 8), good("IRON", "EXPORT", 1, 5, 4));
        save(C3, 0, good("FUEL", "IMPORT", 1, 33, 30), good("IRON", "IMPORT", 1, 99, 90));
        markets.save("X1-ZZ9", market("X1-ZZ9-B2", 0, good("FUEL", "IMPORT", 1, 999, 999)), T0);

        mvc.perform(get(ROUTE))
                .andExpect(jsonPath("$.opportunities[*].good").value(contains("IRON", "FUEL")));
        mvc.perform(get(ROUTE + "?limit=1"))
                .andExpect(jsonPath("$.truncated").value(true))
                .andExpect(jsonPath("$.opportunities[*].good").value(contains("IRON")));
        mvc.perform(get(ROUTE + "?limit=1000")).andExpect(status().isOk());
        mvc.perform(get("/api/market/v1/systems/X1-ZZ9/opportunities"))
                .andExpect(jsonPath("$.opportunities").isEmpty());
        assertThat(rows()).isEqualTo(2); // None across systems: the read above would hide one.
    }

    @ParameterizedTest
    @ValueSource(strings = {"?limit=0", "?limit=1001", "?limit=all"})
    void aLimitOutOfRangeIs400(String query) throws Exception {
        mvc.perform(get(ROUTE + query)).andExpect(status().isBadRequest());
    }

    @Test
    void theDistanceComesFromTheStoredCoordinates() throws Exception {
        save(B2, 0, good("FUEL", "EXPORT", 1, 10, 8));
        save(C3, 0, good("FUEL", "IMPORT", 1, 33, 30));
        waypoint(B2, 1, 1);
        mvc.perform(get(ROUTE)).andExpect(jsonPath("$.opportunities[0].distance").doesNotExist());

        waypoint(C3, 4, 5);
        mvc.perform(get(ROUTE)).andExpect(jsonPath("$.opportunities[0].distance").value(5.0));
    }

    @Test
    void aResetEmptiesTheTable() throws Exception {
        save(B2, 0, good("FUEL", "EXPORT", 1, 10, 8));
        save(C3, 0, good("FUEL", "IMPORT", 1, 33, 30));

        universe.resetTo(Instant.parse("2027-01-03T00:00:00Z"));

        assertThat(rows()).isZero();
        mvc.perform(get(ROUTE)).andExpect(jsonPath("$.opportunities").isEmpty());
        assertThat(database.getCollection("opportunities").listIndexes())
                .extracting(index -> index.get("key", Document.class).toJson())
                .contains("{\"buySystem\": 1, \"sellSystem\": 1, \"difference\": -1, \"_id\": 1}",
                        "{\"buyAt\": 1}", "{\"sellAt\": 1}");
    }

    private long rows() {
        return database.getCollection("opportunities").countDocuments();
    }

    private void waypoint(String symbol, int x, int y) {
        database.getCollection("waypoints").insertOne(
                new Document("_id", symbol).append("system", SYSTEM).append("x", x).append("y", y));
    }

    private void save(String symbol, int secondsAfter, MarketTradeGood... goods) {
        Market market = market(symbol, secondsAfter, goods);
        markets.save(SYSTEM, market, market.readAt());
    }

    private static Market market(String symbol, int secondsAfter, MarketTradeGood... goods) {
        return new Market(symbol, T0.plusSeconds(secondsAfter), List.of(), List.of(), List.of(), Arrays.asList(goods));
    }

    private static MarketTradeGood good(String symbol, String type, int volume, int purchasePrice, int sellPrice) {
        return new MarketTradeGood(symbol, type, volume, null, null, purchasePrice, sellPrice);
    }
}
