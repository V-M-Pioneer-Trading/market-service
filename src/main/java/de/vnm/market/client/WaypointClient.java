package de.vnm.market.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.vnm.market.model.Position;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * navigation-service's stored listing of a system's waypoints. The request carries no credential,
 * so navigation-service answers from its store or refuses with 401 and never calls the game.
 * Fixed {@value #TIMEOUT_SECONDS} s, body included.
 */
public class WaypointClient {

    static final long TIMEOUT_SECONDS = 5;

    private final String baseUrl;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
            .followRedirects(HttpClient.Redirect.NEVER)
            .proxy(HttpClient.Builder.NO_PROXY)
            .build();

    public WaypointClient(URI baseUrl, ObjectMapper mapper) {
        this.baseUrl = baseUrl.toString();
        this.mapper = mapper;
    }

    /**
     * The waypoints of a system that have whole coordinates; none when the answer is not a readable
     * 200. No answer at all is an {@link IllegalStateException}.
     */
    public List<Position> waypoints(String systemSymbol) {
        CompletableFuture<HttpResponse<byte[]>> exchange = http.sendAsync(
                HttpRequest.newBuilder(URI.create(baseUrl + "/systems/" + systemSymbol + "/waypoints")).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        List<Position> positions = new ArrayList<>();
        try {
            HttpResponse<byte[]> response = exchange.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (response.statusCode() != 200) {
                return positions;
            }
            for (JsonNode waypoint : mapper.readTree(response.body()).path("data")) {
                JsonNode symbol = waypoint.path("symbol");
                JsonNode x = waypoint.path("x");
                JsonNode y = waypoint.path("y");
                if (symbol.isTextual() && x.canConvertToInt() && y.canConvertToInt()) {
                    positions.add(new Position(symbol.asText(), x.intValue(), y.intValue()));
                }
            }
            return positions;
        } catch (IOException e) {
            return List.of();
        } catch (TimeoutException | ExecutionException e) {
            exchange.cancel(true);
            throw new IllegalStateException("navigation-service did not answer: " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("navigation-service read interrupted");
        }
    }
}
