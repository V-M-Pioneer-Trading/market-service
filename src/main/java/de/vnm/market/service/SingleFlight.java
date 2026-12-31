package de.vnm.market.service;

import de.vnm.market.exception.ApiException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;

/**
 * Coalesces concurrent live fetches for one key into one upstream call (navigation-service's). The
 * first caller runs {@code fetch} on its own thread; callers arriving meanwhile wait for that
 * result, at most {@value #JOIN_SECONDS} s so they cannot fill the request threads, then get 504.
 * The fetch goes on. The entry is removed before the result is published; a failure reaches every
 * caller as the same instance and leaves nothing behind.
 */
final class SingleFlight<T> {

    static final long JOIN_SECONDS = 10;

    private final ConcurrentHashMap<String, CompletableFuture<T>> calls = new ConcurrentHashMap<>();

    T run(String key, Supplier<T> fetch) {
        CompletableFuture<T> mine = new CompletableFuture<>();
        CompletableFuture<T> existing = calls.putIfAbsent(key, mine);
        if (existing != null) {
            return join(key, existing);
        }
        try {
            T result = fetch.get();
            calls.remove(key, mine);
            mine.complete(result);
            return result;
        } catch (Throwable t) {
            calls.remove(key, mine);
            mine.completeExceptionally(t);
            throw sneaky(t);
        }
    }

    private T join(String key, CompletableFuture<T> running) {
        try {
            return running.get(JOIN_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw sneaky(e.getCause());
        } catch (TimeoutException e) {
            throw new ApiException(HttpStatus.GATEWAY_TIMEOUT,
                    "st-gateway has not answered for " + key + " within " + JOIN_SECONDS + " s");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "interrupted while waiting for " + key);
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> E sneaky(Throwable t) throws E {
        throw (E) t;
    }
}
