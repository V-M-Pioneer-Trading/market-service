package de.vnm.market.service;

import de.vnm.market.client.AuthStatusClient;
import de.vnm.market.repository.UniverseStateRepository;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Empties the stored data when the game was reset. The signal is auth-service's public status:
 * it adds no game request, and a restart compares with the date stored in {@code universe_state},
 * so a reset that happened while this service was down is seen and the same reset is never acted
 * on twice.
 *
 * <p>Dates compare as instants and only move forward. With no stored date everything is emptied
 * too. The store is emptied first and the date stored last, with no transaction: if the second
 * step is lost, the next poll empties again.
 */
@Service
public class UniverseResetWatcher {

    private static final Logger log = LoggerFactory.getLogger(UniverseResetWatcher.class);

    private final AuthStatusClient status;
    private final UniverseStateRepository state;
    private boolean failing;
    /** The older date last warned about, so a repeated stale answer logs once. */
    private Instant warnedOlder;

    public UniverseResetWatcher(AuthStatusClient status, UniverseStateRepository state) {
        this.status = status;
        this.state = state;
    }

    /** One poll. Never throws: a failure is one WARN per streak, then the next poll tries again. */
    public void poll() {
        try {
            // An absent date (auth-service mid re-registration) says nothing: keep the store.
            status.resetDate().ifPresent(this::observe);
            if (failing) {
                log.info("Universe reset check works again");
                failing = false;
            }
        } catch (RuntimeException e) {
            if (!failing) {
                log.warn("Universe reset check failed, will retry: {}", e.getMessage());
                failing = true;
            }
        }
    }

    private void observe(Instant observed) {
        Optional<Instant> stored = state.resetDate();
        if (stored.isPresent() && !observed.isAfter(stored.get())) {
            if (observed.isBefore(stored.get()) && !observed.equals(warnedOlder)) {
                warnedOlder = observed;
                log.warn("auth-service reports reset date {}, older than the stored {}: keeping the stored data",
                        observed, stored.get());
            }
            return;
        }
        state.empty();
        state.save(observed);
        log.info("Universe reset seen (reset date {}): emptied all stored data", observed);
    }
}
