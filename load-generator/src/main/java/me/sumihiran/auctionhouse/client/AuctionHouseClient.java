package me.sumihiran.auctionhouse.client;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import me.sumihiran.auctionhouse.checker.CommandRecord;
import me.sumihiran.auctionhouse.http.Json;
import me.sumihiran.auctionhouse.http.ServerTimings;
import me.sumihiran.auctionhouse.projections.Balances.Balance;
import me.sumihiran.auctionhouse.projections.OpenAuctions.OpenAuction;
import me.sumihiran.auctionhouse.rules.Command;
import me.sumihiran.auctionhouse.rules.Decision;
import tools.jackson.core.type.TypeReference;

/**
 * Client of the auction house's HTTP interface, which records how its commands ended.
 */
public final class AuctionHouseClient implements AutoCloseable {

    private static final Duration PATIENCE = Duration.ofMinutes(1);

    private final String address;
    private final CommandRecord record;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .executor(Executors.newVirtualThreadPerTaskExecutor())
            .build();

    /**
     * Create a new {@code AuctionHouseClient}.
     *
     * @param address where the auction house listens, such as {@code http://localhost:8080}
     * @param record takes the end of every command
     */
    public AuctionHouseClient(String address, CommandRecord record) {
        this.address = address;
        this.record = record;
    }

    /**
     * Send a command and wait up to a minute for the decision.
     *
     * <p>The returned future fails with a {@link GivenUpException} if conflicts wore the command
     * out. Any other failure leaves open whether the command's events were stored.
     *
     * @param command the command to send
     * @return a future with the decision
     */
    public CompletableFuture<Decision> send(Command command) {
        var request = request("/commands/" + command.getClass().getSimpleName())
                .POST(BodyPublishers.ofByteArray(Json.write((Object) command))).build();
        return http.sendAsync(request, BodyHandlers.ofByteArray())
                .thenApply(answer -> switch (answer.statusCode()) {
                    case 200 -> Json.readDecision(answer.body());
                    case 409 -> throw new GivenUpException(new String(answer.body()));
                    default -> throw unexpected(answer);
                })
                .whenComplete((decision, failure) -> record.ended(command, decision, failure));
    }

    /**
     * Find an open auction.
     *
     * @param auction the auction to look for
     * @return a future with the auction, or with an empty {@code Optional} if it isn't open
     */
    public CompletableFuture<Optional<OpenAuction>> findAuction(UUID auction) {
        return http.sendAsync(request("/auctions/" + auction).build(), BodyHandlers.ofByteArray())
                .thenApply(answer -> answer.statusCode() == 404
                        ? Optional.empty()
                        : Optional.of(Json.read(successful(answer), new TypeReference<OpenAuction>() {})));
    }

    /**
     * Return the open auctions at this moment, by identifier.
     */
    public Map<UUID, OpenAuction> openAuctions() {
        return get("/auctions", new TypeReference<Map<UUID, OpenAuction>>() {}).join();
    }

    /**
     * Return everyone's balance at this moment, by participant.
     */
    public Map<UUID, Balance> balances() {
        return get("/balances", new TypeReference<Map<UUID, Balance>>() {}).join();
    }

    /**
     * Ask what the auction house has timed since its start.
     *
     * @return a future with the timings
     */
    public CompletableFuture<ServerTimings> timings() {
        return get("/timings", new TypeReference<ServerTimings>() {});
    }

    private <T> CompletableFuture<T> get(String path, TypeReference<T> type) {
        return http.sendAsync(request(path).build(), BodyHandlers.ofByteArray())
                .thenApply(answer -> Json.read(successful(answer), type));
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(address + path)).timeout(PATIENCE);
    }

    private static byte[] successful(HttpResponse<byte[]> answer) {
        if (answer.statusCode() != 200) {
            throw unexpected(answer);
        }
        return answer.body();
    }

    private static IllegalStateException unexpected(HttpResponse<byte[]> answer) {
        return new IllegalStateException(answer.statusCode() + " " + new String(answer.body()));
    }

    /**
     * Wait for the requests on their way, then close the connections.
     */
    @Override
    public void close() {
        http.close();
    }
}
