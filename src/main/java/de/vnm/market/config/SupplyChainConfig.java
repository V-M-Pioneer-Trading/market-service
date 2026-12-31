package de.vnm.market.config;

import de.vnm.market.service.SupplyChainService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The supply chain's timer (meta#522): each tick looks at the store and calls the game only when
 * the chain of the current universe is missing. On unless
 * {@code market.supply-chain.enabled=false}, which only tests set.
 */
@Configuration
public class SupplyChainConfig {

    private static final long INTERVAL_MS = 10_000;

    @Component
    @ConditionalOnProperty(name = "market.supply-chain.enabled", havingValue = "true", matchIfMissing = true)
    static class Timer {

        private final SupplyChainService supplyChain;

        Timer(SupplyChainService supplyChain) {
            this.supplyChain = supplyChain;
        }

        @Scheduled(initialDelay = 0, fixedDelay = INTERVAL_MS)
        void poll() {
            supplyChain.poll();
        }
    }
}
