package de.vnm.market.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.vnm.market.model.Market;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * navigation-service's stored reads, for the copy (meta#480; goes with it). No request carries a
 * credential, so navigation-service answers from its store or refuses and never calls the game.
 * Fixed {@value #TIMEOUT_SECONDS} s per request, body included.
 *
 * <p>An answer that is not a usable 200 gives nothing; only no answer at all throws.
 */
public class NavigationClient {

    static final long TIMEOUT_SECONDS = 5;
    private static final String READ_AT = "X-Read-At";
    private static final Logger log = LoggerFactory.getLogger(NavigationClient.class);

    /** navigation-service gave no answer: the rest of the pass would fare no better. */
    public static class UnreachableException extends RuntimeException {
        UnreachableException(String message) {
            super(message);
        }
    }

    private final String baseUrl;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
            .followRedirects(HttpClient.Redirect.NEVER)
            .proxy(HttpClient.Builder.NO_PROXY)
            .build();

    public NavigationClient(URI baseUrl, ObjectMapper mapper) {
        this.baseUrl = baseUrl.toString();
        this.mapper = mapper;
    }

    /** The systems whose waypoints navigation-service holds. */
    public List<String> chartedSystems() {
        List<String> systems = new ArrayList<>();
        data("/systems").forEach(system -> {
            if (system.path("charted").asBoolean()) {
                systems.add(system.path("symbol").asText());
            }
        });
        return systems;
    }

    /** The system's waypoints that have a marketplace. */
    public List<String> marketplaces(String systemSymbol) {
        List<String> marketplaces = new ArrayList<>();
        data("/systems/" + systemSymbol + "/waypoints").forEach(waypoint -> {
            for (JsonNode trait : waypoint.path("traits")) {
                if (trait.path("symbol").asText().equals("MARKETPLACE")) {
                    marketplaces.add(waypoint.path("symbol").asText());
                }
            }
        });
        return marketplaces;
    }

    /**
     * The stored market, or nothing: not stored, not readable, or without the time it was read
     * ({@value #READ_AT}), which decides whether it may replace what is here.
     */
    public Optional<Market> storedMarket(String waypointSymbol) {
        HttpResponse<byte[]> response = get("/waypoints/" + waypointSymbol + "/market");
        Optional<String> readAt = response.headers().firstValue(READ_AT);
        if (response.statusCode() != 200 || readAt.isEmpty()) {
            return Optional.empty();
        }
        try {
            JsonNode market = mapper.readTree(response.body());
            if (!market.isObject()) {
                return Optional.empty();
            }
            // Milliseconds, as the store keeps them.
            return Optional.of(MarketJson.market(waypointSymbol, market,
                    Instant.parse(readAt.get()).truncatedTo(ChronoUnit.MILLIS)));
        } catch (IOException | RuntimeException e) {
            log.warn("Stored market of {} from navigation-service not readable: {}", waypointSymbol,
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** The {@code data} list of a listing; empty when refused or unreadable. */
    private Iterable<JsonNode> data(String path) {
        HttpResponse<byte[]> response = get(path);
        if (response.statusCode() != 200) {
            log.debug("navigation-service answered {} for {}", response.statusCode(), path);
            return List.of();
        }
        try {
            return mapper.readTree(response.body()).path("data");
        } catch (IOException e) {
            log.warn("navigation-service's answer for {} is not readable", path);
            return List.of();
        }
    }

    private HttpResponse<byte[]> get(String path) {
        CompletableFuture<HttpResponse<byte[]>> exchange = http.sendAsync(
                HttpRequest.newBuilder(URI.create(baseUrl + path)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        try {
            return exchange.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            exchange.cancel(true);
            throw new UnreachableException("navigation-service did not answer within " + TIMEOUT_SECONDS + " s");
        } catch (ExecutionException e) {
            throw new UnreachableException("navigation-service not reachable: "
                    + e.getCause().getClass().getSimpleName());
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new UnreachableException("navigation-service read interrupted");
        }
    }
}
