package me.sumihiran.auctionhouse;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * The server that all tests share.
 *
 * <p>This is the proxy's development server in a container, or a server that is already running if
 * one is given as {@code -Dauctionhouse.server=host:port}.
 */
public final class TestServer {

    private static final String RUNNING = System.getProperty("auctionhouse.server");

    private TestServer() {}

    /**
     * Return the host name and gRPC port of the server, starting the container on first use.
     */
    public static String address() {
        return RUNNING != null ? RUNNING : Container.ADDRESS;
    }

    private static final class Container {
        static final String ADDRESS = start();

        // Testcontainers removes the container when the tests end.
        @SuppressWarnings("resource")
        private static String start() {
            var proxy = new GenericContainer<>("ghcr.io/sumihiran/axon-postgres-proxy:0.1.0-alpha.2")
                    .withCommand("start-dev")
                    .withExposedPorts(8124, 9024)
                    .waitingFor(Wait.forHttp("/health").forPort(9024));
            proxy.start();
            var createContext = HttpRequest.newBuilder(URI.create(
                            "http://" + proxy.getHost() + ":" + proxy.getMappedPort(9024) + "/v1/context/init"))
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .build();
            try (var http = HttpClient.newHttpClient()) {
                var response = http.send(createContext, BodyHandlers.ofString());
                if (response.statusCode() >= 300) {
                    throw new IllegalStateException("cannot create the context: " + response.body());
                }
            } catch (java.io.IOException | InterruptedException e) {
                throw new IllegalStateException("cannot create the context", e);
            }
            return proxy.getHost() + ":" + proxy.getMappedPort(8124);
        }
    }
}
