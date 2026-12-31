package de.vnm.market.config;

import de.vnm.market.service.NavigationCopy;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.Scheduled;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class NavigationCopyConfigTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withBean(NavigationCopy.class, () -> mock(NavigationCopy.class))
            .withUserConfiguration(NavigationCopyConfig.Timer.class);

    @Test
    void theTimerIsOnUnlessSwitchedOff() {
        context.run(running -> assertThat(running).hasSingleBean(NavigationCopyConfig.Timer.class));
        context.withPropertyValues("market.navigation-copy.enabled=false")
                .run(running -> assertThat(running).doesNotHaveBean(NavigationCopyConfig.Timer.class));
    }

    /** A fixed delay counts from the end of a pass, so a slow one is never overtaken by the next. */
    @Test
    void aPassStartsAMinuteAfterTheLastOneEnded() throws NoSuchMethodException {
        Scheduled schedule = NavigationCopyConfig.Timer.class.getDeclaredMethod("pass")
                .getAnnotation(Scheduled.class);

        assertThat(schedule.fixedDelay()).isEqualTo(60_000);
        assertThat(schedule.fixedRate()).isEqualTo(-1);
        assertThat(schedule.cron()).isEmpty();
    }
}
