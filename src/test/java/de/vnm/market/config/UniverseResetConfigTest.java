package de.vnm.market.config;

import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UniverseResetConfigTest {

    @Test
    void theProductionIntrospectionUrlBecomesTheSiblingStatusUrl() {
        assertThat(UniverseResetConfig.statusUrl("http://auth-service:80/auth/v1/introspect"))
                .hasToString("http://auth-service:80/auth/v1/status");
    }

    @Test
    void aUrlNotEndingInIntrospectRefusesToStart() {
        assertThatThrownBy(() -> UniverseResetConfig.statusUrl("http://localhost:3005/auth/v1/check"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("AUTH_INTROSPECTION_URL");
        assertThatThrownBy(() -> UniverseResetConfig.statusUrl(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void thePollRunsAtStartupAndThenEverySixtySeconds() throws Exception {
        Method poll = UniverseResetConfig.Timer.class.getDeclaredMethod("poll");
        Scheduled scheduled = poll.getAnnotation(Scheduled.class);

        assertThat(scheduled.initialDelay()).isZero();
        assertThat(scheduled.fixedDelay()).isEqualTo(60_000);
    }
}
