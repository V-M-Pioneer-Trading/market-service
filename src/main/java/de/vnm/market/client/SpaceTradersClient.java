package de.vnm.market.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.vnm.market.exception.ApiException;
import de.vnm.market.model.Market;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The two game reads this service makes, through st-gateway's shared rate budget: a market
 * (navigation-service's client, its market part) and the supply chain.
 *
 * <p>A market read sends exactly one credential: the caller's {@code Authorization}, byte for byte, from
 * which st-gateway derives the queue lane (auth-design.md decision 2). Never a game token (the
 * gateway injects it) and never a priority hint.
 *
 * <p>Every failure leaves as an {@link ApiException}: st-gateway's own status, message and pacing
 * headers wherever it answered, 504 where it did not, 502 for an answer that cannot be read (meta's
 * {@code docs/design/upstream-errors.md}; cases in {@code src/test/resources/gateway-errors.json}).
 */
@Component
public class SpaceTradersClient {

    private static final Logger log = LoggerFactory.getLogger(SpaceTradersClient.class);

    private static final int MAX_MESSAGE_LENGTH = 500;
    /** The game has some 130 produced goods of a few inputs each. */
    private static final int MAX_CHAIN_GOODS = 1000;
    private static final int MAX_INPUTS = 50;
    private static final Pattern GOOD = Pattern.compile("[A-Z0-9_]{1,64}");
    private static final int MAX_ERROR_BODY_BYTES = 64 * 1024;
    private static final List<String> FORWARDED_HEADERS =
            List.of("Retry-After", "X-RateLimit-Limit", "X-RateLimit-Remaining", "X-RateLimit-Reset");

    /**
     * How long one request may wait for st-gateway: it retries a 429 itself for up to 150 s of
     * backoff, plus as much again for queue waits and round trips (navigation-service's basis).
     */
    static final Duration READ_TIMEOUT = Duration.ofSeconds(300);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public SpaceTradersClient(RestClient.Builder builder, ObjectMapper objectMapper,
                              @Value("${spacetraders.base-url}") String baseUrl) {
        this(builder.baseUrl(baseUrl)
                .requestFactory(ClientHttpRequestFactoryBuilder.detect()
                        .build(ClientHttpRequestFactorySettings.defaults().withReadTimeout(READ_TIMEOUT)))
                .build(), objectMapper);
    }

    /** Takes a ready client and leaves its request factory alone (mock-server tests). */
    SpaceTradersClient(RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
    }

    /** One live read; {@code readAt} of the result is when the answer arrived. */
    public Market fetchMarket(String systemSymbol, String waypointSymbol, String callerAuthorization) {
        String context = "market at " + waypointSymbol;
        log.info("Game call: {}", context);
        RestClient.RequestHeadersSpec<?> request = restClient.get()
                .uri("/systems/{system}/waypoints/{waypoint}/market", systemSymbol, waypointSymbol);
        if (callerAuthorization != null && !callerAuthorization.isBlank()) {
            request = request.header(HttpHeaders.AUTHORIZATION, callerAuthorization);
        }
        String body = body(request, context);
        JsonNode data = requireData(body, context);
        // Milliseconds, as the store keeps them.
        return MarketJson.market(waypointSymbol, data, Instant.now().truncatedTo(ChronoUnit.MILLIS));
    }

    /**
     * What each produced good is made from. A public read of the game, so no credential goes out:
     * st-gateway injects the game token and queues the call in its {@code background} lane.
     * Names that are no symbols are left out; an answer without any good is a 502.
     */
    public Map<String, List<String>> fetchSupplyChain() {
        String context = "the supply chain";
        log.info("Game call: {}", context);
        String body = body(restClient.get().uri("/market/supply-chain"), context);
        Map<String, List<String>> chain = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> good : requireData(body, context).path("exportToImportMap").properties()) {
            if (chain.size() < MAX_CHAIN_GOODS && GOOD.matcher(good.getKey()).matches()) {
                List<String> inputs = new ArrayList<>();
                for (JsonNode input : good.getValue()) {
                    if (inputs.size() < MAX_INPUTS && input.isTextual() && GOOD.matcher(input.asText()).matches()) {
                        inputs.add(input.asText());
                    }
                }
                chain.put(good.getKey(), inputs);
            }
        }
        if (chain.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "SpaceTraders sent no supply chain");
        }
        return chain;
    }

    private String body(RestClient.RequestHeadersSpec<?> request, String context) {
        try {
            return request.retrieve()
                    .onStatus(HttpStatusCode::isError, (req, res) -> {
                        throw relay(res, context);
                    })
                    .body(String.class);
        } catch (RestClientException e) {
            throw new ApiException(HttpStatus.GATEWAY_TIMEOUT,
                    "st-gateway did not answer while fetching " + context + ": " + e.getMessage());
        }
    }

    /** Turns st-gateway's answer into this service's, changing as little as possible. */
    private ApiException relay(ClientHttpResponse res, String context) throws IOException {
        HttpStatusCode status = res.getStatusCode();
        String body = new String(res.getBody().readNBytes(MAX_ERROR_BODY_BYTES), StandardCharsets.UTF_8);
        String message = upstreamMessage(body);
        log.warn("st-gateway answered {} for {}: {}", status, context, message);

        Map<String, String> pacing = new LinkedHashMap<>();
        for (String name : FORWARDED_HEADERS) {
            String value = res.getHeaders().getFirst(name);
            if (value != null) {
                pacing.put(name, value);
            }
        }
        return new ApiException(status, message, pacing);
    }

    /** {@code error.message}, or else the raw body, truncated. */
    private String upstreamMessage(String body) {
        try {
            JsonNode message = objectMapper.readTree(body).path("error").path("message");
            if (message.isTextual() && !message.asText().isBlank()) {
                return message.asText();
            }
        } catch (Exception e) {
            // Not our envelope. Fall through to the raw body.
        }
        if (body.isBlank()) {
            return "st-gateway returned an error with no message";
        }
        return body.length() > MAX_MESSAGE_LENGTH ? body.substring(0, MAX_MESSAGE_LENGTH) : body;
    }

    /** The {@code data} envelope every single-resource SpaceTraders response carries. */
    private JsonNode requireData(String body, String context) {
        JsonNode root = null;
        if (body != null && !body.isBlank()) {
            try {
                root = objectMapper.readTree(body);
            } catch (Exception e) {
                throw new ApiException(HttpStatus.BAD_GATEWAY,
                        "Failed to parse SpaceTraders response for " + context + ": " + e.getMessage());
            }
        }
        JsonNode data = root == null ? null : root.path("data");
        if (data == null || data.isMissingNode() || data.isNull()) {
            throw new ApiException(HttpStatus.BAD_GATEWAY,
                    "SpaceTraders response for " + context + " carried no data payload");
        }
        return data;
    }
}
