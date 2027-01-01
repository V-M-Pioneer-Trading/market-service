package de.vnm.market.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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

    private record Answer(int status, String body) {
    }

    private final HttpServer server;
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final List<Received> received = new CopyOnWriteArrayList<>();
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
            received.add(new Received(exchange.getRequestMethod(), path,
                    exchange.getRequestHeaders().getFirst("Authorization")));
            onRequest.accept(path);
            Answer answer = answers.getOrDefault(path, new Answer(401, ""));
            byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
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

    public void answer(String path, int status, String body) {
        answers.put(path, new Answer(status, body));
    }

    public void onRequest(Consumer<String> action) {
        onRequest = action;
    }

    public void reset() {
        answers.clear();
        received.clear();
        onRequest = path -> {
        };
    }

    public List<Received> received() {
        return List.copyOf(received);
    }

    @Override
    public void close() {
        server.stop(0);
        threads.shutdownNow();
    }
}
