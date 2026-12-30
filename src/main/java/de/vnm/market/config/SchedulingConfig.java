package de.vnm.market.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on the timers: the store probe. Their thread count is in {@code application.properties}. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
