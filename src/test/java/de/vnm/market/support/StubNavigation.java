package de.vnm.market.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * A loopback stand-in for navigation-service's stored reads. An unknown path is a 401, which is
 * what an anonymous caller gets for something not stored.
 */
public final class StubNavigation implements AutoCloseable {

    private static final String BASE = "/api/navigation/v1";

    /** @param authorization the header as it arrived, or null when there was none */
    public record Received(String method, String pathAndQuery, String authorization) {
    }

    private record Answer(int status, String readAt, String body) {
    }

    private final HttpServer server;
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicInteger mostInFlight = new AtomicInteger();
    private final CountDownLatch closed = new CountDownLatch(1);
    private volatile String hanging;
    private volatile Consumer<String> onRequest = path -> {
    };

    private StubNavigation() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().toString().substring(BASE.length());
            mostInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            received.add(new Received(exchange.getRequestMethod(), path,
                    exchange.getRequestHeaders().getFirst("Authorization")));
            onRequest.accept(path);
            if (path.equals(hanging)) {
                try {
                    closed.await(60, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            Answer answer = answers.getOrDefault(path, new Answer(401, null, ""));
            byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
            if (answer.readAt() != null) {
                exchange.getResponseHeaders().add("X-Read-At", answer.readAt());
            }
            inFlight.decrementAndGet();
            exchange.sendResponseHeaders(answer.status(), bytes.length == 0 ? -1 : bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.setExecutor(threads);
        server.start();
    }

    public static StubNavigation start() {
        return new StubNavigation();
    }

    public URI url() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + BASE);
    }

    /** The known systems, all charted. */
    public void systems(String... symbols) {
        List<String> data = new ArrayList<>();
        for (String symbol : symbols) {
            data.add("{\"symbol\":\"" + symbol + "\",\"charted\":true}");
        }
        answer("/systems", 200, null, "{\"data\":[" + String.join(",", data) + "]}");
    }

    /** A system's listing: the markets have the MARKETPLACE trait, the others do not. */
    public void waypoints(String system, List<String> markets, List<String> others) {
        List<String> data = new ArrayList<>();
        markets.forEach(symbol -> data.add(waypoint(symbol, "MARKETPLACE")));
        others.forEach(symbol -> data.add(waypoint(symbol, "STRIPPED")));
        answer("/systems/" + system + "/waypoints", 200, null, "{\"data\":[" + String.join(",", data) + "]}");
    }

    /** A stored market; {@code purchasePrice} null means an answer without prices. */
    public void market(String symbol, String readAt, Integer purchasePrice) {
        String goods = purchasePrice == null ? "" : ",\"tradeGoods\":[{\"symbol\":\"FUEL\",\"type\":\"EXPORT\","
                + "\"tradeVolume\":180,\"purchasePrice\":" + purchasePrice + ",\"sellPrice\":68}]";
        answer(marketPath(symbol), 200, readAt,
                "{\"symbol\":\"" + symbol + "\",\"exports\":[{\"symbol\":\"FUEL\",\"name\":\"Fuel\"}],"
                        + "\"imports\":[],\"exchange\":[]" + goods + "}");
    }

    public static String marketPath(String symbol) {
        return "/waypoints/" + symbol + "/market";
    }

    public void answer(String path, int status, String readAt, String body) {
        answers.put(path, new Answer(status, readAt, body));
    }

    /** This path is not answered until the stub is closed; null ends that for later requests. */
    public void hang(String path) {
        hanging = path;
    }

    public void onRequest(Consumer<String> action) {
        onRequest = action;
    }

    public void reset() {
        answers.clear();
        received.clear();
        mostInFlight.set(0);
        hanging = null;
        onRequest = path -> {
        };
    }

    public List<Received> received() {
        return List.copyOf(received);
    }

    public int mostInFlight() {
        return mostInFlight.get();
    }

    @Override
    public void close() {
        closed.countDown();
        server.stop(0);
        threads.shutdownNow();
    }

    private static String waypoint(String symbol, String trait) {
        return "{\"symbol\":\"" + symbol + "\",\"traits\":[{\"symbol\":\"" + trait + "\"}]}";
    }
}
