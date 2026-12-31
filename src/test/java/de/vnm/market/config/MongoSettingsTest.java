package de.vnm.market.config;

import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class MongoSettingsTest {

    @Test
    void anSrvHostSignsInToAtlasAsTheHostsAwsRole() {
        MongoClientSettings settings = MongoSettings.from("cluster.example.invalid", "mongodb://ignored:27017");

        assertThat(settings.getClusterSettings().getSrvHost()).isEqualTo("cluster.example.invalid");
        assertThat(settings.getSslSettings().isEnabled()).isTrue();
        assertThat(settings.getCredential().getMechanism()).isEqualTo("MONGODB-AWS");
        assertThat(settings.getCredential().getUserName()).isNull();
        assertThat(settings.getCredential().getPassword()).isNull();
        assertLimits(settings);
    }

    @Test
    void withoutAnSrvHostTheUriIsUsedWithNoPasswordAndTheSameLimits() {
        MongoClientSettings settings = MongoSettings.from("", "mongodb://market-mongo:27017/?socketTimeoutMS=0");

        assertThat(settings.getClusterSettings().getHosts()).extracting(Object::toString)
                .containsExactly("market-mongo:27017");
        assertThat(settings.getCredential()).isNull();
        assertThat(settings.getSslSettings().isEnabled()).isFalse();
        assertLimits(settings);
    }

    @Test
    void theDefaultIsALocalMongoDb() {
        MongoClientSettings settings = MongoSettings.from(null, null);

        assertThat(settings.getClusterSettings().getHosts()).extracting(Object::toString)
                .containsExactly("localhost:27017");
    }

    @Test
    void creatingTheClientDoesNotWaitForAHostThatDoesNotResolve() {
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            MongoClient client = MongoClients.create(MongoSettings.from("nothing.invalid", null));
            client.close();
        });
    }

    private static void assertLimits(MongoClientSettings settings) {
        assertThat(settings.getClusterSettings().getServerSelectionTimeout(TimeUnit.MILLISECONDS)).isEqualTo(2_000);
        assertThat(settings.getSocketSettings().getConnectTimeout(TimeUnit.MILLISECONDS)).isEqualTo(2_000);
        assertThat(settings.getSocketSettings().getReadTimeout(TimeUnit.MILLISECONDS)).isEqualTo(5_000);
        assertThat(settings.getRetryReads()).isFalse();
        assertThat(settings.getConnectionPoolSettings().getMaxWaitTime(TimeUnit.MILLISECONDS)).isEqualTo(2_000);
        assertThat(settings.getConnectionPoolSettings().getMaxSize()).isEqualTo(10);
    }
}
