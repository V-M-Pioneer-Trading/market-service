package de.vnm.market;

import com.mongodb.client.MongoDatabase;
import de.vnm.market.repository.UniverseStateRepository;
import de.vnm.market.support.StubStatus;
import de.vnm.market.support.TestEnvironment;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** As deployed: the timer is on unless switched off, and the first poll runs at startup. */
@SpringBootTest(properties = "market.reset-watch.enabled=true")
@DirtiesContext // Stops the timer with the class, so it polls no stub that is gone.
class ResetWatchOnTest {

    private static final StubStatus AUTH = StubStatus.start();

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry registry) {
        AUTH.resetDate("2026-12-27");
        TestEnvironment.register(registry);
        registry.add("AUTH_INTROSPECTION_URL", AUTH::introspectionUrl);
    }

    @AfterAll
    static void close() {
        AUTH.close();
    }

    @Autowired MongoDatabase database;
    @Autowired UniverseStateRepository state;

    @Test
    void theStartupPollStoresTheResetDateInTheMarketDatabase() throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(20));
        while (state.resetDate().isEmpty() && Instant.now().isBefore(deadline)) {
            Thread.sleep(100);
        }

        assertThat(database.getName()).isEqualTo("market");
        assertThat(state.resetDate()).contains(Instant.parse("2026-12-27T00:00:00Z"));
        assertThat(AUTH.calls()).isEqualTo(1);
    }
}
