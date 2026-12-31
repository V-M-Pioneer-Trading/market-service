package de.vnm.market.api;

import com.mongodb.client.MongoDatabase;
import de.vnm.market.client.SpaceTradersClient;
import de.vnm.market.repository.MarketRepository;
import de.vnm.market.repository.SupplyChainRepository;
import de.vnm.market.repository.UniverseStateRepository;
import de.vnm.market.service.SupplyChainService;
import de.vnm.market.support.StubGateway;
import de.vnm.market.support.TestEnvironment;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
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
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The supply chain: read once per universe through a stub st-gateway, answered from a real MongoDB. */
@SpringBootTest
@AutoConfigureMockMvc
class SupplyChainTest {

    private static final StubGateway GATEWAY = StubGateway.start();
    private static final Instant RESET = Instant.parse("2026-12-27T00:00:00Z");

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
    @Autowired SpaceTradersClient game;
    @Autowired SupplyChainRepository chains;
    @Autowired MarketRepository markets;
    /** A fresh one per test, as after a start: a pause left by another test would hide the call. */
    private SupplyChainService chain;

    @BeforeEach
    void clean() {
        GATEWAY.reset();
        universe.empty();
        database.getCollection("universe_state").deleteMany(new Document());
        universe.save(RESET);
        database.getCollection("supply_chain").deleteMany(new Document());
        chain = restarted();
        GATEWAY.answer(200, fixture(), Map.of());
    }

    @Test
    void theChainIsReadOnceThroughTheGatewayWithoutACredential() {
        chain.poll();
        chain.poll();

        assertThat(GATEWAY.received())
                .containsExactly(new StubGateway.Received("/proxy/market/supply-chain", null));
    }

    @Test
    void aSecondStartWithAStoredChainMakesNoCall() {
        chain.poll();

        restarted().poll();

        assertThat(GATEWAY.received()).hasSize(1);
    }

    @Test
    void afterAResetItIsReadAgainOnce() {
        chain.poll();

        universe.resetTo(RESET.plusSeconds(7 * 24 * 3600));
        chain.poll();
        chain.poll();

        assertThat(GATEWAY.received()).hasSize(2);
    }

    @Test
    void withoutAStoredResetDateNothingIsReadYet() {
        database.getCollection("universe_state").deleteMany(new Document());

        chain.poll();

        assertThat(GATEWAY.received()).isEmpty();
    }

    @Test
    void aResetDuringTheCallLeavesNothingStored() throws Exception {
        GATEWAY.hold();
        Thread poll = new Thread(chain::poll);
        poll.start();
        for (int i = 0; i < 500 && GATEWAY.received().isEmpty(); i++) {
            Thread.sleep(20);
        }
        universe.resetTo(RESET.plusSeconds(3600));
        GATEWAY.release();
        poll.join(10_000);

        assertThat(database.getCollection("supply_chain").countDocuments()).isZero();
    }

    @Test
    void fabMatsIsMadeFromIronAndQuartzSandAndIronFromItsOre() throws Exception {
        chain.poll();

        mvc.perform(get(path("FAB_MATS")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.goodSymbol").value("FAB_MATS"))
                .andExpect(jsonPath("$.known").value(true))
                .andExpect(jsonPath("$.truncated").value(false))
                .andExpect(jsonPath("$.goods[*].symbol")
                        .value(contains("FAB_MATS", "IRON", "QUARTZ_SAND", "IRON_ORE")))
                .andExpect(jsonPath("$.goods[0].madeFrom").value(contains("IRON", "QUARTZ_SAND")))
                .andExpect(jsonPath("$.goods[1].madeFrom").value(contains("IRON_ORE")))
                .andExpect(jsonPath("$.goods[3].madeFrom").isEmpty())
                .andExpect(jsonPath("$.usedFor").isEmpty())
                .andExpect(jsonPath("$.goods[0].exportedBy").doesNotExist())
                .andExpect(jsonPath("$.marketsStored").doesNotExist());
        assertThat(GATEWAY.received()).hasSize(1);
    }

    @Test
    void whatAGoodIsUsedForIsOneStepOnly() throws Exception {
        chain.poll();

        mvc.perform(get(path("IRON")))
                .andExpect(jsonPath("$.usedFor[*].symbol").value(contains("FAB_MATS", "MACHINERY")));
    }

    @Test
    void beforeTheChainIsStoredAGoodIsNotKnownRatherThanRaw() throws Exception {
        mvc.perform(get(path("IRON_ORE")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.known").value(false))
                .andExpect(jsonPath("$.goods[*].symbol").value(contains("IRON_ORE")))
                .andExpect(jsonPath("$.goods[0].madeFrom").doesNotExist())
                .andExpect(jsonPath("$.usedFor").doesNotExist());
        assertThat(GATEWAY.received()).isEmpty();
    }

    @Test
    void eachGoodListsTheSystemsStoredExportersAndImporters() throws Exception {
        chain.poll();
        store("X1-AA1-B2", "X1-AA1", List.of("IRON"), List.of("FAB_MATS"));
        store("X1-AA1-A1", "X1-AA1", List.of("FAB_MATS"), List.of("IRON_ORE"));
        store("X1-BB2-C3", "X1-BB2", List.of("FAB_MATS"), List.of("IRON"));

        mvc.perform(get(path("FAB_MATS")).param("system", "X1-AA1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.systemSymbol").value("X1-AA1"))
                .andExpect(jsonPath("$.marketsStored").value(2))
                .andExpect(jsonPath("$.goods[0].exportedBy").value(contains("X1-AA1-A1")))
                .andExpect(jsonPath("$.goods[0].importedBy").value(contains("X1-AA1-B2")))
                .andExpect(jsonPath("$.goods[1].exportedBy").value(contains("X1-AA1-B2")))
                .andExpect(jsonPath("$.goods[1].importedBy").isEmpty())
                .andExpect(jsonPath("$.goods[3].importedBy").value(contains("X1-AA1-A1")));
        assertThat(GATEWAY.received()).hasSize(1);
    }

    @Test
    void aCycleInTheChainEndsTheWalk() throws Exception {
        answer("\"A\":[\"B\",\"A\"],\"B\":[\"C\"],\"C\":[\"A\"]");
        chain.poll();

        mvc.perform(get(path("A")))
                .andExpect(jsonPath("$.goods[*].symbol").value(contains("A", "B", "C")))
                .andExpect(jsonPath("$.truncated").value(false))
                .andExpect(jsonPath("$.usedFor[*].symbol").value(contains("A", "C")));
    }

    @Test
    void aVeryDeepChainIsCutAndSaysSo() throws Exception {
        StringBuilder map = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            map.append(i == 0 ? "" : ",").append("\"G%d\":[\"G%d\"]".formatted(i, i + 1));
        }
        answer(map.toString());
        chain.poll();

        mvc.perform(get(path("G0")))
                .andExpect(jsonPath("$.goods.length()").value(21))
                .andExpect(jsonPath("$.truncated").value(true));
    }

    @Test
    void namesThatAreNoSymbolsAreLeftOut() throws Exception {
        answer("\"A\":[\"B\",\"no good\",7],\"bad key\":[\"A\"]");
        chain.poll();

        mvc.perform(get(path("A")))
                .andExpect(jsonPath("$.goods[0].madeFrom").value(contains("B")))
                .andExpect(jsonPath("$.usedFor").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"data\":{}}", "{\"data\":{\"exportToImportMap\":{}}}", "nonsense"})
    void anAnswerWithoutAChainStoresNothing(String body) {
        GATEWAY.answer(200, body, Map.of());

        chain.poll();

        assertThat(database.getCollection("supply_chain").countDocuments()).isZero();
    }

    @Test
    void malformedSymbolsAreRefused() throws Exception {
        mvc.perform(get(path("fab-mats"))).andExpect(status().isBadRequest());
        mvc.perform(get(path("IRON")).param("system", "X1 AA1")).andExpect(status().isBadRequest());
    }

    private SupplyChainService restarted() {
        return new SupplyChainService(game, universe, chains, markets);
    }

    private static String path(String good) {
        return "/api/market/v1/goods/" + good + "/supply-chain";
    }

    private void answer(String map) {
        GATEWAY.answer(200, "{\"data\":{\"exportToImportMap\":{" + map + "}}}", Map.of());
    }

    private void store(String symbol, String system, List<String> exports, List<String> imports) {
        database.getCollection("markets").insertOne(new Document("_id", symbol)
                .append("system", system)
                .append("readAt", new Date())
                .append("checkedAt", new Date())
                .append("imports", imports)
                .append("exports", exports)
                .append("exchange", List.of()));
    }

    private static String fixture() {
        try (var in = SupplyChainTest.class.getResourceAsStream("/supply-chain.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
