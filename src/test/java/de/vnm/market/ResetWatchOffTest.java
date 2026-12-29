package de.vnm.market;

import de.vnm.market.support.StubStatus;
import de.vnm.market.support.TestEnvironment;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** The switch the suite sets (src/test/resources/config): off means auth-service is never asked. */
@SpringBootTest(properties = "market.reset-watch.enabled=false")
class ResetWatchOffTest {

    private static final StubStatus AUTH = StubStatus.start();

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry registry) {
        TestEnvironment.register(registry);
        registry.add("AUTH_INTROSPECTION_URL", AUTH::introspectionUrl);
    }

    @AfterAll
    static void close() {
        AUTH.close();
    }

    @Test
    void noStatusRequestIsSent() throws InterruptedException {
        Thread.sleep(2_000); // The first poll would run at once.

        assertThat(AUTH.calls()).isZero();
    }
}
