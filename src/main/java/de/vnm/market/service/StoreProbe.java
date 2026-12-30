package de.vnm.market.service;

import de.vnm.market.repository.UniverseStateRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Knows whether the store answers, so health never has to ask: a new connection can hang for
 * seconds (sign-in reads the instance's credentials), and every public read would cost a round
 * trip to Atlas. The probe is one signed-in read, so "up" means network, sign-in and read right.
 * "Down" until the first success.
 */
@Service
public class StoreProbe {

    private static final long INTERVAL_MS = 10_000;
    private static final Logger log = LoggerFactory.getLogger(StoreProbe.class);

    private final UniverseStateRepository repository;
    private volatile boolean up;
    private boolean failing;

    public StoreProbe(UniverseStateRepository repository) {
        this.repository = repository;
    }

    public boolean up() {
        return up;
    }

    /** One probe. Never throws: a failure is one WARN per streak. */
    @Scheduled(fixedDelay = INTERVAL_MS)
    void probe() {
        try {
            repository.resetDate();
            if (!up) {
                log.info("Store reachable");
            }
            up = true;
            failing = false;
        } catch (RuntimeException e) {
            up = false;
            if (!failing) {
                log.warn("Store unreachable, will retry every {} s: {}", INTERVAL_MS / 1000, reasons(e));
                failing = true;
            }
        }
    }

    /**
     * The message and those of its causes: for a failed sign-in the driver puts the server's
     * reason in the cause only. The driver hides passwords in its messages.
     */
    private static String reasons(Throwable failure) {
        StringBuilder reasons = new StringBuilder(String.valueOf(failure.getMessage()));
        for (Throwable cause = failure.getCause(); cause != null; cause = cause.getCause()) {
            reasons.append("; caused by: ").append(cause.getMessage());
        }
        return reasons.toString();
    }
}
