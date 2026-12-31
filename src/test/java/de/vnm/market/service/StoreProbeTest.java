package de.vnm.market.service;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import de.vnm.market.config.MongoSettings;
import de.vnm.market.repository.UniverseStateRepository;
import de.vnm.market.support.TestEnvironment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class StoreProbeTest {

    /** The driver's own message names only the credential; the server's reason is in the cause. */
    @Test
    void aFailedSignInIsWarnedOncePerStreakWithItsReasonAndWithoutThePassword(CapturedOutput output) {
        var mongo = TestEnvironment.sharedMongo();
        String address = mongo.getHost() + ":" + mongo.getMappedPort(27017);
        String uri = "mongodb://probeuser:s3cretpw@" + address + "/?authSource=admin&directConnection=true";
        try (MongoClient client = MongoClients.create(MongoSettings.from(null, uri))) {
            StoreProbe probe = new StoreProbe(new UniverseStateRepository(client.getDatabase("market")));

            probe.probe();
            probe.probe();

            assertThat(probe.up()).isFalse();
            assertThat(output.getAll().lines().filter(line -> line.contains("Store unreachable")))
                    .singleElement().asString().contains("Authentication failed");
            assertThat(output.getAll()).doesNotContain("s3cretpw");
        }
    }
}
