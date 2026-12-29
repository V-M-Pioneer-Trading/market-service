package de.vnm.market.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/** A loopback stand-in for auth-service's {@code GET /auth/v1/status}, counting every request. */
public final class StubStatus implements AutoCloseable {

    private final HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private volatile int status = 200;
    private volatile String body = "{}";

    private StubStatus() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", exchange -> {
            if (exchange.getRequestURI().getPath().equals("/auth/v1/status")) {
                calls.incrementAndGet();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    public static StubStatus start() {
        return new StubStatus();
    }

    public void resetDate(String date) {
        answer(200, "{\"resetDate\":\"" + date + "\"}");
    }

    public void answer(int newStatus, String newBody) {
        status = newStatus;
        body = newBody;
    }

    public String introspectionUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/auth/v1/introspect";
    }

    public int calls() {
        return calls.get();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
