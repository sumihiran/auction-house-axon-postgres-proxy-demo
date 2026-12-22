package me.sumihiran.auctionhouse.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import me.sumihiran.auctionhouse.AuctionHouse;
import me.sumihiran.auctionhouse.measure.Timings;
import org.axonframework.eventsourcing.eventstore.AppendEventsTransactionRejectedException;
import tools.jackson.core.JacksonException;

/**
 * HTTP interface of the auction house, on the JDK's own server.
 *
 * <p>It answers the following requests, in {@link Json}:
 * <ul>
 * <li>{@code POST /commands/{name}}: the decision on a command, whether accepted or refused. The
 * status is 409 if conflicts wore the command out, and 500 if it failed otherwise and its events
 * may or may not be stored.</li>
 * <li>{@code GET /auctions}: the open auctions with their leading bids, by identifier.</li>
 * <li>{@code GET /auctions/{id}}: one open auction.</li>
 * <li>{@code GET /balances}: everyone's balance, by participant.</li>
 * <li>{@code GET /timings}: the {@link ServerTimings}.</li>
 * <li>{@code GET /health}: 200 while the auction house runs.</li>
 * </ul>
 */
public final class HttpApi implements AutoCloseable {

    /**
     * How many connections may wait to be accepted, for bursts of new ones.
     */
    private static final int BACKLOG = 1_024;

    static {
        // The server closes idle connections after 30 seconds, and at once when 200 are idle. A
        // client that sends a command at that moment can't tell whether it arrived.
        System.getProperties().putIfAbsent("sun.net.httpserver.idleInterval", "300");
        System.getProperties().putIfAbsent("sun.net.httpserver.maxIdleConnections", "10000");
        // Otherwise an answer can wait 40 ms for the client to confirm its headers.
        System.getProperties().putIfAbsent("sun.net.httpserver.nodelay", "true");
    }

    private final AuctionHouse house;
    private final Timings timings;
    private final HttpServer server;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * Create a new {@code HttpApi} and start to answer requests.
     *
     * @param house the application to put on the network
     * @param timings what to show under {@code /timings}; takes the time to handle each command,
     * from its request to its decision with every attempt in between
     * @param port the port to listen on, or 0 for any free one
     * @throws IOException if the port can't be opened
     */
    public HttpApi(AuctionHouse house, Timings timings, int port) throws IOException {
        this.house = house;
        this.timings = timings;
        server = HttpServer.create(new InetSocketAddress(port), BACKLOG);
        server.setExecutor(threads);
        server.createContext("/", this::answer);
        server.start();
    }

    /**
     * Return the port that this server listens on.
     */
    public int port() {
        return server.getAddress().getPort();
    }

    private void answer(HttpExchange exchange) throws IOException {
        try (exchange) {
            Answer answer;
            try {
                answer = answerTo(exchange);
            } catch (JacksonException | IllegalArgumentException e) {
                answer = Answer.error(400, e.getMessage());
            } catch (RuntimeException e) {
                answer = Answer.error(500, e.toString());
            }
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(answer.status, answer.body.length);
            exchange.getResponseBody().write(answer.body);
        }
    }

    private Answer answerTo(HttpExchange exchange) throws IOException {
        String[] path = exchange.getRequestURI().getPath().substring(1).split("/", 2);
        String detail = path.length > 1 ? path[1] : "";
        // Read in any case, so that the connection can be used again.
        byte[] body = exchange.getRequestBody().readAllBytes();
        return switch (exchange.getRequestMethod() + " " + path[0]) {
            case "POST commands" -> decide(detail, body);
            case "GET auctions" -> detail.isEmpty()
                    ? Answer.ok(house.openAuctions().all())
                    : house.openAuctions().find(UUID.fromString(detail)).map(Answer::ok)
                            .orElseGet(() -> Answer.error(404, "no such open auction"));
            case "GET balances" -> Answer.ok(house.balances().all());
            case "GET timings" -> Answer.ok(new ServerTimings(house.conflicts(), timings.snapshot().encoded()));
            case "GET health" -> Answer.ok(Map.of("status", "up"));
            default -> Answer.error(404, "nothing at " + exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
        };
    }

    private Answer decide(String name, byte[] body) {
        var type = Json.commandType(name);
        if (type.isEmpty()) {
            return Answer.error(404, "no such command: " + name);
        }
        long start = System.nanoTime();
        var command = Json.readCommand(body, type.get());
        String timing = "handling " + name;
        try {
            var decision = house.send(command).whenComplete((_, failure) ->
                    timings.time(failure == null ? timing : timing + ", failed", System.nanoTime() - start)).join();
            return new Answer(200, Json.write(decision));
        } catch (CompletionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return Answer.error(cause instanceof AppendEventsTransactionRejectedException ? 409 : 500, cause.toString());
        }
    }

    /**
     * Stop answering requests.
     */
    @Override
    public void close() {
        server.stop(0);
        threads.shutdownNow();
    }

    private record Answer(int status, byte[] body) {
        static Answer ok(Object value) {
            return new Answer(200, Json.write(value));
        }

        static Answer error(int status, String message) {
            return new Answer(status, Json.write(Map.of("error", String.valueOf(message))));
        }
    }
}
