package de.vnm.market;

import de.vnm.market.support.TestEnvironment;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** Nothing listens on the store's port: the service starts and says so (meta#479 criterion 2). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StoreDownAtStartTest {

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry registry) {
        TestEnvironment.register(registry, "mongodb://127.0.0.1:" + TestEnvironment.closedPort());
    }

    @LocalServerPort
    int port;

    @Test
    void bothHealthPathsAnswer200WithinTwoSecondsAndSayTheStoreIsDown() throws Exception {
        for (String path : HttpHealth.PATHS) {
            var response = HttpHealth.get(port, path);

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("{\"status\":\"ok\",\"store\":\"down\"}");
        }
    }
}
