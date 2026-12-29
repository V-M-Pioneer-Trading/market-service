package de.vnm.market;

import de.vnm.market.support.TestEnvironment;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The store's port accepts connections and nothing answers (a paused container), which is what
 * makes a request-time ping slow. Unpaused, the running service finds it without a restart.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StorePausedAtStartTest {

    private static final GenericContainer<?> MONGO = TestEnvironment.newMongo();

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry registry) {
        MONGO.start();
        MONGO.getDockerClient().pauseContainerCmd(MONGO.getContainerId()).exec();
        TestEnvironment.register(registry, TestEnvironment.uri(MONGO));
    }

    @AfterAll
    static void stop() {
        MONGO.stop();
    }

    @LocalServerPort
    int port;

    @Test
    void healthSaysDownWhilePausedAndUpOnceTheStoreAnswers() throws Exception {
        for (String path : HttpHealth.PATHS) {
            var response = HttpHealth.get(port, path);

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("\"store\":\"down\"");
        }

        MONGO.getDockerClient().unpauseContainerCmd(MONGO.getContainerId()).exec();

        Instant deadline = Instant.now().plus(Duration.ofSeconds(40));
        String body = HttpHealth.get(port, "/health").body();
        while (!body.contains("\"store\":\"up\"") && Instant.now().isBefore(deadline)) {
            Thread.sleep(500);
            body = HttpHealth.get(port, "/health").body();
        }
        assertThat(body).isEqualTo("{\"status\":\"ok\",\"store\":\"up\"}");
    }
}
