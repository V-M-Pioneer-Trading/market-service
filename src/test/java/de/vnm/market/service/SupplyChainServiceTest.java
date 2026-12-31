package de.vnm.market.service;

import de.vnm.market.client.SpaceTradersClient;
import de.vnm.market.exception.ApiException;
import de.vnm.market.repository.MarketRepository;
import de.vnm.market.repository.SupplyChainRepository;
import de.vnm.market.repository.UniverseStateRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SupplyChainServiceTest {

    private final SpaceTradersClient game = mock(SpaceTradersClient.class);
    private final UniverseStateRepository universe = mock(UniverseStateRepository.class);
    private final SupplyChainRepository chains = mock(SupplyChainRepository.class);
    private Instant now = Instant.parse("2026-12-31T00:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    };
    private final SupplyChainService service = new SupplyChainService(game, universe, chains, mock(MarketRepository.class), clock);

    @Test
    void aFailedReadIsTriedAgainAfterAPauseThatDoublesUpToAnHour() {
        when(universe.resetDate()).thenReturn(Optional.of(Instant.EPOCH));
        when(chains.resetDate()).thenReturn(Optional.empty());
        when(game.fetchSupplyChain()).thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "no credential"));

        service.poll();
        int calls = 1;
        for (int minutes : new int[] {1, 2, 4, 8, 16, 32, 60, 60}) {
            pass(Duration.ofMinutes(minutes).minusSeconds(1));
            verify(game, times(calls)).fetchSupplyChain();
            pass(Duration.ofSeconds(1));
            verify(game, times(++calls)).fetchSupplyChain();
        }
    }

    @Test
    void aSuccessForgetsThePause() {
        when(universe.resetDate()).thenReturn(Optional.of(Instant.EPOCH));
        when(chains.resetDate()).thenReturn(Optional.empty());
        when(game.fetchSupplyChain())
                .thenThrow(new ApiException(HttpStatus.BAD_GATEWAY, "x"))
                .thenReturn(Map.of("IRON", List.of("IRON_ORE")));
        doAnswer(call -> {
            ((Runnable) call.getArgument(1)).run();
            return null;
        }).when(universe).unlessReset(any(), any());

        service.poll();
        pass(Duration.ofMinutes(1));
        service.poll(); // Still nothing stored (the mock says so): read at once, no pause left over.

        verify(game, times(3)).fetchSupplyChain();
    }

    @Test
    void aStoreThatWasDownDoesNotDelayTheFirstRead() {
        when(universe.resetDate()).thenThrow(new IllegalStateException("store down"));
        for (int i = 0; i < 8; i++) {
            pass(Duration.ofMinutes(10));
        }
        verify(game, never()).fetchSupplyChain();

        doReturn(Optional.of(Instant.EPOCH)).when(universe).resetDate();
        when(chains.resetDate()).thenReturn(Optional.empty());
        service.poll();

        verify(game).fetchSupplyChain();
    }

    @Test
    void thePauseIsForgottenOnceThereIsNothingToRead() {
        when(universe.resetDate()).thenReturn(Optional.of(Instant.EPOCH));
        when(chains.resetDate()).thenReturn(Optional.empty());
        when(game.fetchSupplyChain()).thenThrow(new ApiException(HttpStatus.BAD_GATEWAY, "x"));
        service.poll();

        when(chains.resetDate()).thenReturn(Optional.of(Instant.EPOCH)); // Stored, say by another instance.
        service.poll();
        when(universe.resetDate()).thenReturn(Optional.of(Instant.EPOCH.plusSeconds(1)));
        service.poll();

        verify(game, times(2)).fetchSupplyChain();
    }

    @Test
    void storeTroubleDuringAPauseDoesNotShortenIt() {
        when(universe.resetDate()).thenReturn(Optional.of(Instant.EPOCH));
        when(chains.resetDate()).thenReturn(Optional.empty());
        when(game.fetchSupplyChain()).thenThrow(new ApiException(HttpStatus.BAD_GATEWAY, "x"));
        service.poll();

        doThrow(new IllegalStateException("store down")).when(chains).resetDate();
        pass(Duration.ofSeconds(10));
        doReturn(Optional.empty()).when(chains).resetDate();
        pass(Duration.ofSeconds(10));

        verify(game).fetchSupplyChain();
    }

    /** The game call is already spent: a store that keeps refusing must not cost one per tick. */
    @Test
    void aRefusedSaveStartsThePauseToo() {
        when(universe.resetDate()).thenReturn(Optional.of(Instant.EPOCH));
        when(chains.resetDate()).thenReturn(Optional.empty());
        when(game.fetchSupplyChain()).thenReturn(Map.of("IRON", List.of("IRON_ORE")));
        doThrow(new IllegalStateException("refused")).when(universe).unlessReset(any(), any());

        service.poll();
        pass(Duration.ofSeconds(59));
        verify(game).fetchSupplyChain();
        pass(Duration.ofSeconds(1));
        verify(game, times(2)).fetchSupplyChain();
    }

    private void pass(Duration time) {
        now = now.plus(time);
        service.poll();
    }
}
