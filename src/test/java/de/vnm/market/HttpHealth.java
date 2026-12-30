package de.vnm.market;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Reads a health path of a running service, giving up after the 2 s the deploy's own check allows. */
final class HttpHealth {

    static final String[] PATHS = {"/health", "/api/market/health"};

    private static final Duration LIMIT = Duration.ofSeconds(2);
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(LIMIT).build();

    private HttpHealth() {
    }

    static HttpResponse<String> get(int port, String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(LIMIT)
                .build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
