package de.vnm.market.api;

import com.mongodb.client.MongoDatabase;
import de.vnm.market.introspection.TestCenter;
import de.vnm.market.repository.UniverseStateRepository;
import de.vnm.market.support.StubGateway;
import de.vnm.market.support.TestEnvironment;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The market routes over HTTP, against a stub st-gateway, a stub auth-service and a real MongoDB. */
@SpringBootTest
@AutoConfigureMockMvc
class MarketRoutesTest {

    private static final StubGateway GATEWAY = StubGateway.start();
    private static final String SYMBOL = "X1-AA1-B2";
    private static final String PATH = "/api/market/v1/waypoints/" + SYMBOL + "/market";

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
    @Autowired UniverseStateRepository universe;

    @BeforeEach
    void clean() {
        GATEWAY.reset();
        database.getCollection("markets").deleteMany(new Document());
        database.getCollection("universe_state").deleteMany(new Document());
    }

    @Test
    void aVisitorIsToldAMarketIsNotStoredAndCausesNoGameCall() throws Exception {
        mvc.perform(get(PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("No cached data for market " + SYMBOL
                        + "; sign in to fetch it live"));

        assertThat(GATEWAY.received()).isEmpty();
    }

    @Test
    void aVisitorGetsTheStoredMarketAtAnyAge() throws Exception {
        Instant readAt = Instant.now().minus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        store(SYMBOL, "X1-AA1", readAt, true);

        mvc.perform(get(PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.symbol").value(SYMBOL))
                .andExpect(jsonPath("$.readAt").value(readAt.toString()))
                .andExpect(jsonPath("$.exports[0].symbol").value("FUEL"))
                .andExpect(jsonPath("$.imports").isEmpty())
                .andExpect(jsonPath("$.tradeGoods[0].purchasePrice").value(72));

        assertThat(GATEWAY.received()).isEmpty();
    }

    @Test
    void aSessionGetsAMarketCheckedUnderAMinuteAgoFromTheStore() throws Exception {
        store(SYMBOL, "X1-AA1", ago(50), true);

        mvc.perform(signedIn(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$.tradeGoods").isArray());

        assertThat(GATEWAY.received()).isEmpty();
    }

    @Test
    void aSessionReadsAMarketCheckedOverAMinuteAgoLiveAndItIsStored() throws Exception {
        store(SYMBOL, "X1-AA1", ago(61), true);
        GATEWAY.market(SYMBOL, goods(99));

        mvc.perform(signedIn(PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tradeGoods[0].purchasePrice").value(99))
                .andExpect(jsonPath("$.tradeGoods[0].supply").value("HIGH"))
                .andExpect(jsonPath("$.tradeGoods[0].activity").doesNotExist())
                .andExpect(jsonPath("$.exports[0].name").doesNotExist())
                .andExpect(jsonPath("$.transactions").doesNotExist());

        assertThat(GATEWAY.received()).singleElement().isEqualTo(new StubGateway.Received(
                "/proxy/systems/X1-AA1/waypoints/" + SYMBOL + "/market", TestCenter.OPERATOR_BEARER));
        mvc.perform(get(PATH)).andExpect(jsonPath("$.tradeGoods[0].purchasePrice").value(99));
    }

    @Test
    void aForcedReadIsAlwaysLiveForAnyVerifiedSessionAndNeverForAVisitor() throws Exception {
        store(SYMBOL, "X1-AA1", ago(1), true);
        GATEWAY.market(SYMBOL, goods(99));

        mvc.perform(get(PATH + "?forceRefresh=true")).andExpect(status().isUnauthorized());
        assertThat(GATEWAY.received()).isEmpty();

        mvc.perform(get(PATH + "?forceRefresh=true").header("Authorization", TestCenter.SCOPELESS_BEARER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tradeGoods[0].purchasePrice").value(99));
        assertThat(GATEWAY.received()).extracting(StubGateway.Received::authorization)
                .containsExactly(TestCenter.SCOPELESS_BEARER);
    }

    /** meta#464: the game sends prices only while one of our ships is there. */
    @ParameterizedTest
    @ValueSource(strings = {"missing", "[]"})
    void anAnswerWithoutPricesLeavesTheStoredPricesAndTheirTimeAndCountsAsACheck(String spelling)
            throws Exception {
        Instant readAt = ago(3600);
        store(SYMBOL, "X1-AA1", readAt, true);
        GATEWAY.market(SYMBOL, spelling.equals("missing") ? null : spelling);

        mvc.perform(signedIn(PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tradeGoods").doesNotExist());

        mvc.perform(signedIn(PATH))
                .andExpect(jsonPath("$.tradeGoods[0].purchasePrice").value(72))
                .andExpect(jsonPath("$.readAt").value(readAt.toString()));
        assertThat(GATEWAY.received()).hasSize(1);
    }

    @Test
    void anAnswerWithoutPricesIsStoredWhereNoPricesWere() throws Exception {
        Instant readAt = ago(3600);
        store(SYMBOL, "X1-AA1", readAt, false);
        GATEWAY.market(SYMBOL, null);

        mvc.perform(signedIn(PATH)).andExpect(status().isOk());

        mvc.perform(get(PATH))
                .andExpect(jsonPath("$.tradeGoods").doesNotExist())
                .andExpect(jsonPath("$.readAt").value(org.hamcrest.Matchers.not(readAt.toString())));
    }

    @Test
    void twoForcedReadsAtOnceShareOneGameCall() throws Exception {
        GATEWAY.market(SYMBOL, goods(99));
        GATEWAY.hold();
        CompletableFuture<MvcResult> first = read(signedIn(PATH + "?forceRefresh=true"));
        awaitGameCall();
        CompletableFuture<MvcResult> second = read(signedIn(PATH + "?forceRefresh=true"));
        Thread.sleep(1000);
        GATEWAY.release();

        assertThat(first.get(10, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
        assertThat(second.get(10, TimeUnit.SECONDS).getResponse().getContentAsString())
                .isEqualTo(first.get().getResponse().getContentAsString());
        assertThat(GATEWAY.received()).hasSize(1);
    }

    @Test
    void aCallerWhoJoinedARunningReadGets504AfterTenSecondsAndTheAnswerIsStillStored() throws Exception {
        GATEWAY.market(SYMBOL, goods(99));
        GATEWAY.hold();
        CompletableFuture<MvcResult> first = read(signedIn(PATH));
        awaitGameCall();
        Instant joined = Instant.now();

        mvc.perform(signedIn(PATH)).andExpect(status().isGatewayTimeout());

        assertThat(joined).isBefore(Instant.now().minusSeconds(9));
        GATEWAY.release();
        assertThat(first.get(10, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
        mvc.perform(get(PATH)).andExpect(jsonPath("$.tradeGoods[0].purchasePrice").value(99));
        assertThat(GATEWAY.received()).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "404 | Market not found.",
            "429 | You have reached your API limit.",
            "503 | SpaceTraders credential not configured",
    })
    void theGatewaysRefusalsAreRelayed(int code, String message) throws Exception {
        GATEWAY.answer(code, "{\"error\":{\"message\":\"" + message + "\"}}",
                code == 429 ? Map.of("Retry-After", "3") : Map.of());

        var result = mvc.perform(signedIn(PATH))
                .andExpect(status().is(code))
                .andExpect(jsonPath("$.detail").value(message));
        if (code == 429) {
            result.andExpect(header().string("Retry-After", "3"));
        }
        assertThat(database.getCollection("markets").countDocuments()).isZero();
    }

    /** A price the game did not send as an int must not be stored as 0 or wrapped. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "\"tradeVolume\":180 | \"other\":1",
            "\"purchasePrice\":99 | \"other\":1",
            "\"sellPrice\":68 | \"other\":1",
            "\"tradeVolume\":180 | \"tradeVolume\":null",
            "\"purchasePrice\":99 | \"purchasePrice\":null",
            "\"sellPrice\":68 | \"sellPrice\":null",
            "\"purchasePrice\":99 | \"purchasePrice\":3000000000",
            "\"sellPrice\":68 | \"sellPrice\":72.9",
    })
    void aGoodWithoutAWholeNumberIs502AndNothingIsStored(String sent, String bad) throws Exception {
        store(SYMBOL, "X1-AA1", ago(3600), true);
        GATEWAY.market(SYMBOL, goods(99).replace(sent, bad));

        mvc.perform(signedIn(PATH)).andExpect(status().isBadGateway());

        mvc.perform(get(PATH)).andExpect(jsonPath("$.tradeGoods[0].purchasePrice").value(72));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/market/v1/waypoints/NODASH/market", "/api/market/v1/waypoints/X1 AA1-B2/market",
            "/api/market/v1/systems/X1 AA1/markets"})
    void aMalformedSymbolIs400(String path) throws Exception {
        mvc.perform(signedIn(path)).andExpect(status().isBadRequest());

        assertThat(GATEWAY.received()).isEmpty();
    }

    @Test
    void aResetDuringTheGameCallLeavesNothingStored() throws Exception {
        universe.resetTo(Instant.parse("2026-12-20T00:00:00Z"));
        GATEWAY.market(SYMBOL, goods(99));
        GATEWAY.hold();
        CompletableFuture<MvcResult> running = read(signedIn(PATH));
        awaitGameCall();

        universe.resetTo(Instant.parse("2026-12-27T00:00:00Z"));
        GATEWAY.release();

        assertThat(running.get(10, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
        assertThat(database.getCollection("markets").countDocuments()).isZero();
    }

    @Test
    void theSystemReadListsEveryStoredMarketOfThatSystemSortedAndNeverCallsTheGame() throws Exception {
        Instant readAt = ago(7200);
        store("X1-AA1-C3", "X1-AA1", readAt, false);
        store(SYMBOL, "X1-AA1", readAt, true);
        store("X1-ZZ9-B2", "X1-ZZ9", readAt, true);

        for (MockHttpServletRequestBuilder request : List.of(get("/api/market/v1/systems/X1-AA1/markets"),
                signedIn("/api/market/v1/systems/X1-AA1/markets"))) {
            mvc.perform(request)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.systemSymbol").value("X1-AA1"))
                    .andExpect(jsonPath("$.markets.length()").value(2))
                    .andExpect(jsonPath("$.markets[0].symbol").value(SYMBOL))
                    .andExpect(jsonPath("$.markets[0].tradeGoods[0].sellPrice").value(68))
                    .andExpect(jsonPath("$.markets[0].readAt").value(readAt.toString()))
                    .andExpect(jsonPath("$.markets[1].symbol").value("X1-AA1-C3"))
                    .andExpect(jsonPath("$.markets[1].tradeGoods").doesNotExist());
        }
        mvc.perform(get("/api/market/v1/systems/X1-QQ5/markets"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markets").isEmpty());
        assertThat(GATEWAY.received()).isEmpty();
    }

    /** Nothing fills the store by itself: after a reset a price comes back with a signed-in read. */
    @Test
    void afterAResetAPriceComesBackOnlyWithASignedInRead() throws Exception {
        universe.resetTo(Instant.parse("2026-12-20T00:00:00Z"));
        store(SYMBOL, "X1-AA1", ago(10), true);
        universe.resetTo(Instant.parse("2026-12-27T00:00:00Z"));
        GATEWAY.market(SYMBOL, goods(99));

        mvc.perform(get("/api/market/v1/systems/X1-AA1/markets"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markets").isEmpty());
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        assertThat(GATEWAY.received()).isEmpty();

        mvc.perform(signedIn(PATH)).andExpect(status().isOk());

        assertThat(GATEWAY.received()).hasSize(1);
        mvc.perform(get(PATH)).andExpect(jsonPath("$.tradeGoods[0].purchasePrice").value(99));
    }

    @Test
    void withTheStorePausedEveryReadIs503AndNoGameCallIsSpent() throws Exception {
        var mongo = TestEnvironment.sharedMongo();
        mongo.getDockerClient().pauseContainerCmd(mongo.getContainerId()).exec();
        try {
            for (MockHttpServletRequestBuilder request : List.of(get(PATH), signedIn(PATH),
                    signedIn(PATH + "?forceRefresh=true"), get("/api/market/v1/systems/X1-AA1/markets"))) {
                Instant started = Instant.now();
                mvc.perform(request).andExpect(status().isServiceUnavailable());
                // One read timeout, no retry: a hanging store does not hold a request thread longer.
                assertThat(Duration.between(started, Instant.now())).isLessThan(Duration.ofSeconds(8));
            }
            assertThat(GATEWAY.received()).isEmpty();
        } finally {
            mongo.getDockerClient().unpauseContainerCmd(mongo.getContainerId()).exec();
        }
    }

    private static Instant ago(long seconds) {
        return Instant.now().minusSeconds(seconds).truncatedTo(ChronoUnit.SECONDS);
    }

    private static MockHttpServletRequestBuilder signedIn(String path) {
        return get(path).header("Authorization", TestCenter.OPERATOR_BEARER);
    }

    private static String goods(int purchasePrice) {
        return "[{\"symbol\":\"FUEL\",\"type\":\"EXPORT\",\"tradeVolume\":180,\"supply\":\"HIGH\","
                + "\"purchasePrice\":" + purchasePrice + ",\"sellPrice\":68}]";
    }

    private CompletableFuture<MvcResult> read(MockHttpServletRequestBuilder request) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return mvc.perform(request).andReturn();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private static void awaitGameCall() throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(10);
        while (GATEWAY.received().isEmpty() && Instant.now().isBefore(deadline)) {
            Thread.sleep(20);
        }
        assertThat(GATEWAY.received()).isNotEmpty();
    }

    private void store(String symbol, String system, Instant readAt, boolean priced) {
        Document market = new Document("_id", symbol)
                .append("system", system)
                .append("readAt", Date.from(readAt))
                .append("checkedAt", Date.from(readAt))
                .append("imports", List.of())
                .append("exports", List.of("FUEL"))
                .append("exchange", List.of());
        if (priced) {
            market.append("goods", List.of(new Document("symbol", "FUEL").append("type", "EXPORT")
                    .append("tradeVolume", 180).append("purchasePrice", 72).append("sellPrice", 68)));
        }
        database.getCollection("markets").insertOne(market);
    }
}
