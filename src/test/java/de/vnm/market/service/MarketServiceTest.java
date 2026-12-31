package de.vnm.market.service;

import de.vnm.market.auth.Session;
import de.vnm.market.client.SpaceTradersClient;
import de.vnm.market.model.Market;
import de.vnm.market.repository.MarketRepository;
import de.vnm.market.repository.UniverseStateRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MarketServiceTest {

    private static final String SYMBOL = "X1-AA1-B2";

    @Test
    void aForcedReadIsNeverAnsweredFromTheStoreByARunningUnforcedOne() throws Exception {
        MarketRepository repository = mock(MarketRepository.class);
        SpaceTradersClient gateway = mock(SpaceTradersClient.class);
        Market stored = market(Instant.now().minusSeconds(86_400));
        Market live = market(Instant.now());
        CountDownLatch inRecheck = new CountDownLatch(1);
        CountDownLatch forcedHasJoined = new CountDownLatch(1);
        // The unforced read misses, and on the re-check inside its flight finds the row fresh.
        when(repository.find(SYMBOL)).thenReturn(Optional.empty()).thenAnswer(call -> {
            inRecheck.countDown();
            forcedHasJoined.await(5, TimeUnit.SECONDS);
            return Optional.of(new MarketRepository.Stored(stored, Instant.now()));
        });
        when(gateway.fetchMarket("X1-AA1", SYMBOL, "Bearer f")).thenReturn(live);
        MarketService service = new MarketService(repository, mock(UniverseStateRepository.class), gateway);
        Session session = mock(Session.class);

        CompletableFuture<Market> unforced = CompletableFuture.supplyAsync(
                () -> service.market(SYMBOL, session, false, "Bearer u"));
        assertThat(inRecheck.await(5, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Market> forced = CompletableFuture.supplyAsync(
                () -> service.market(SYMBOL, session, true, "Bearer f"));
        Thread.sleep(500);
        forcedHasJoined.countDown();

        assertThat(unforced.get(5, TimeUnit.SECONDS)).isEqualTo(stored);
        assertThat(forced.get(5, TimeUnit.SECONDS)).isEqualTo(live);
    }

    private static Market market(Instant readAt) {
        return new Market(SYMBOL, readAt, List.of(), List.of(), List.of(), null);
    }
}
