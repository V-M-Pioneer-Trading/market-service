package de.vnm.market;

import com.mongodb.client.MongoDatabase;
import de.vnm.market.repository.UniverseStateRepository;
import de.vnm.market.support.StubGateway;
import de.vnm.market.support.TestEnvironment;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** As deployed: the timer is on, and a game call that hangs holds up nothing else. */
@SpringBootTest(properties = "market.supply-chain.enabled=true")
@AutoConfigureMockMvc
@DirtiesContext // Stops the timer with the class, so it calls no stub that is gone.
class SupplyChainTimerOnTest {

    private static final StubGateway GATEWAY = StubGateway.start();

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry registry) {
        GATEWAY.answer(200, "{\"data\":{\"exportToImportMap\":{\"IRON\":[\"IRON_ORE\"]}}}", Map.of());
        GATEWAY.hold();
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

    @Test
    void theTimerReadsTheChainAndAHangingCallHoldsUpNeitherHealthNorAWrite() throws Exception {
        database.getCollection("supply_chain").deleteMany(new Document());
        universe.save(Instant.parse("2026-12-27T00:00:00Z"));
        await(() -> !GATEWAY.received().isEmpty());

        mvc.perform(get("/health")).andExpect(status().isOk());
        universe.unlessReset(universe.resetDate(), () -> { }); // Returns: the call holds no lock.

        GATEWAY.release();
        await(() -> database.getCollection("supply_chain").countDocuments() == 1);
        assertThat(GATEWAY.received()).hasSize(1);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (!condition.getAsBoolean()) {
            assertThat(Instant.now()).isBefore(deadline);
            Thread.sleep(100);
        }
    }
}
