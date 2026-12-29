package de.vnm.market.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;

/**
 * What every {@code @SpringBootTest} runs against. The store is a MongoDB container the tests
 * start themselves; both Mongo variables are always set here, so none is ever taken from the
 * environment. The auth-service address points at a port nothing listens on.
 */
public final class TestEnvironment {

    private static GenericContainer<?> mongo;

    private TestEnvironment() {
    }

    /** Against the suite's shared MongoDB container. */
    public static void register(DynamicPropertyRegistry registry) {
        String uri = uri(sharedMongo());
        register(registry, uri);
    }

    /** Against the given MongoDB address: a test's own container, or a port nothing answers on. */
    public static void register(DynamicPropertyRegistry registry, String mongoUri) {
        registry.add("MONGODB_SRV_HOST", () -> "");
        registry.add("MONGODB_URI", () -> mongoUri);
        registry.add("AUTH_INTROSPECTION_URL", () -> "http://127.0.0.1:" + closedPort() + "/auth/v1/introspect");
        registry.add("AUTH_INTROSPECTION_SECRET", () -> "test-secret");
    }

    public static synchronized GenericContainer<?> sharedMongo() {
        if (mongo == null) {
            mongo = newMongo();
            mongo.start(); // Testcontainers removes it when the JVM ends.
        }
        return mongo;
    }

    public static GenericContainer<?> newMongo() {
        return new GenericContainer<>("mongo:8.0").withExposedPorts(27017);
    }

    public static String uri(GenericContainer<?> container) {
        return "mongodb://" + container.getHost() + ":" + container.getMappedPort(27017);
    }

    /** A loopback port that was free a moment ago and has no listener. */
    public static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
