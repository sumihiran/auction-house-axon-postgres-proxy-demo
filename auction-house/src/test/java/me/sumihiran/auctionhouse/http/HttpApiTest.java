package me.sumihiran.auctionhouse.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import me.sumihiran.auctionhouse.AuctionHouse;
import me.sumihiran.auctionhouse.TestServer;
import me.sumihiran.auctionhouse.measure.Timings;
import me.sumihiran.auctionhouse.projections.Balances.Balance;
import me.sumihiran.auctionhouse.projections.OpenAuctions.OpenAuction;
import me.sumihiran.auctionhouse.rules.Command;
import me.sumihiran.auctionhouse.rules.Command.ChangeEmail;
import me.sumihiran.auctionhouse.rules.Command.DepositMoney;
import me.sumihiran.auctionhouse.rules.Command.PlaceBid;
import me.sumihiran.auctionhouse.rules.Command.RegisterItem;
import me.sumihiran.auctionhouse.rules.Command.RegisterParticipant;
import me.sumihiran.auctionhouse.rules.Command.SettleAuction;
import me.sumihiran.auctionhouse.rules.Decision;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionOpened;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionSettled;
import me.sumihiran.auctionhouse.rules.DomainEvent.BidPlaced;
import me.sumihiran.auctionhouse.rules.DomainEvent.EmailChanged;
import me.sumihiran.auctionhouse.rules.DomainEvent.ItemRegistered;
import me.sumihiran.auctionhouse.rules.DomainEvent.MoneyDeposited;
import me.sumihiran.auctionhouse.rules.DomainEvent.ParticipantRegistered;
import me.sumihiran.auctionhouse.rules.Refusal;
import org.axonframework.common.infra.ComponentDescriptor;
import org.axonframework.eventsourcing.eventstore.AppendEventsTransactionRejectedException;
import org.axonframework.messaging.commandhandling.CommandBus;
import org.axonframework.messaging.commandhandling.CommandHandler;
import org.axonframework.messaging.commandhandling.CommandMessage;
import org.axonframework.messaging.commandhandling.CommandResultMessage;
import org.axonframework.messaging.core.QualifiedName;
import org.axonframework.messaging.core.unitofwork.ProcessingContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;

/**
 * Tests for {@link HttpApi}, which go through the network as any client does.
 */
class HttpApiTest {

    /**
     * Precise to the nanosecond, which must survive the way through JSON.
     */
    private static final Instant CLOSING = Instant.parse("2026-12-20T12:01:00.123456789Z");

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-20T12:00:00Z"));
    private final AtomicReference<Throwable> failure = new AtomicReference<>();
    private final AtomicReference<Throwable> failureOfNextAttempt = new AtomicReference<>();
    private final HttpClient http = HttpClient.newHttpClient();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final UUID item = UUID.randomUUID();
    private final UUID auction = UUID.randomUUID();
    private AuctionHouse house;
    private HttpApi api;

    @BeforeEach
    void open() throws IOException {
        var timings = new Timings();
        InstantSource clock = now::get;
        house = new AuctionHouse(TestServer.address(), clock, registry -> {
            timings.observe(registry);
            registry.registerDecorator(CommandBus.class, AuctionHouse.RETRY_ORDER + 1,
                    (config, name, bus) -> new FailingCommandBus(bus, failure::get));
            registry.registerDecorator(CommandBus.class, AuctionHouse.RETRY_ORDER - 2,
                    (config, name, bus) -> new FailingCommandBus(bus, () -> failureOfNextAttempt.getAndSet(null)));
        });
        api = new HttpApi(house, timings, 0);
    }

    @AfterEach
    void close() {
        api.close();
        house.close();
        http.close();
    }

    @Test
    void decides_every_command() throws Exception {
        assertAccepted(new RegisterParticipant(alice, alice + "@example.com", 100),
                new ParticipantRegistered(alice, alice + "@example.com"), new MoneyDeposited(alice, 100));
        assertAccepted(new RegisterParticipant(bob, bob + "@example.com", 100),
                new ParticipantRegistered(bob, bob + "@example.com"), new MoneyDeposited(bob, 100));
        assertAccepted(new ChangeEmail(bob, "new-" + bob + "@example.com"),
                new EmailChanged(bob, bob + "@example.com", "new-" + bob + "@example.com"));
        assertAccepted(new DepositMoney(bob, 50), new MoneyDeposited(bob, 50));
        assertAccepted(new RegisterItem(item, alice, "vase"), new ItemRegistered(item, alice, "vase"));
        assertAccepted(new Command.OpenAuction(auction, item, alice, 10, CLOSING),
                new AuctionOpened(auction, item, alice, 10, CLOSING));
        assertAccepted(new PlaceBid(auction, bob, 20), new BidPlaced(auction, bob, 20, null));
        assertEquals(Decision.refuse(Refusal.ALREADY_LEADING), decisionOn(new PlaceBid(auction, bob, 30)));
        now.set(CLOSING);
        assertAccepted(new SettleAuction(auction), new AuctionSettled(auction, item, alice, bob, 20));
    }

    @Test
    void shows_the_projections_and_the_timings() throws Exception {
        decisionOn(new RegisterParticipant(alice, alice + "@example.com", 100));
        decisionOn(new RegisterParticipant(bob, bob + "@example.com", 100));
        decisionOn(new RegisterItem(item, alice, "vase"));
        decisionOn(new Command.OpenAuction(auction, item, alice, 10, CLOSING));
        decisionOn(new PlaceBid(auction, bob, 20));
        var shown = new OpenAuction(auction, CLOSING, 10, 20, bob);
        for (int i = 0; i < 200 && !house.openAuctions().find(auction).equals(java.util.Optional.of(shown)); i++) {
            Thread.sleep(50);
        }

        assertEquals(shown, Json.read(get("/auctions/" + auction, 200), new TypeReference<OpenAuction>() {}));
        assertEquals(shown, Json.read(get("/auctions", 200), new TypeReference<Map<UUID, OpenAuction>>() {}).get(auction));
        for (int i = 0; i < 200 && house.balances().find(bob).orElseThrow().reserved() == 0; i++) {
            Thread.sleep(50);
        }
        assertEquals(new Balance(80, 20), Json.read(get("/balances", 200), new TypeReference<Map<UUID, Balance>>() {}).get(bob));
        var timings = Json.read(get("/timings", 200), new TypeReference<ServerTimings>() {}).timings().decoded();
        assertEquals(5, timings.times().get("append").count());
        assertEquals(1, timings.times().get("attempt PlaceBid").count());
        get("/health", 200);
        get("/auctions/" + UUID.randomUUID(), 404);
        get("/elsewhere", 404);
    }

    @Test
    void refuses_what_is_not_a_command() throws Exception {
        assertEquals(404, post("Sing", "{}").statusCode());
        assertEquals(400, post("DepositMoney", "not JSON").statusCode());
        assertEquals(400, post("DepositMoney", "{\"participant\": \"" + bob + "\"}").statusCode(), "no amount");
        assertEquals(400, post("DepositMoney", "{\"amount\": 5}").statusCode(), "nobody");
        assertEquals(400, post("DepositMoney", "{\"participant\": \"" + bob + "\", \"amount\": 0}").statusCode(), "nothing");
        assertEquals(400, statusOf("/auctions/not-an-identifier"));
    }

    @Test
    void tells_a_conflict_from_other_failures() throws Exception {
        String deposit = "{\"participant\": \"" + bob + "\", \"amount\": 5}";
        failure.set(new AppendEventsTransactionRejectedException("conflict"));
        assertEquals(409, post("DepositMoney", deposit).statusCode());
        failure.set(new IllegalStateException("connection lost"));
        var answer = post("DepositMoney", deposit);
        assertEquals(500, answer.statusCode());
        assertTrue(new String(answer.body()).contains("connection lost"));
    }

    @Test
    void times_a_command_from_its_request_to_its_decision_with_all_attempts() throws Exception {
        failureOfNextAttempt.set(new AppendEventsTransactionRejectedException("conflict"));
        decisionOn(new RegisterParticipant(bob, bob + "@example.com", 100));
        failure.set(new IllegalStateException("connection lost"));
        post("DepositMoney", "{\"participant\": \"" + bob + "\", \"amount\": 5}");
        post("DepositMoney", "not JSON");

        var times = Json.read(get("/timings", 200), new TypeReference<ServerTimings>() {}).timings().decoded().times();
        assertEquals(1, times.get("attempt RegisterParticipant, failed").count());
        assertEquals(1, times.get("attempt RegisterParticipant").count());
        assertEquals(Set.of("handling RegisterParticipant", "handling DepositMoney, failed"),
                times.keySet().stream().filter(name -> name.startsWith("handling ")).collect(Collectors.toSet()));
        assertEquals(1, times.get("handling RegisterParticipant").count());
        assertEquals(1, times.get("handling DepositMoney, failed").count());
        assertTrue(times.get("handling RegisterParticipant").max() >= times.get("attempt RegisterParticipant").max());
    }

    private void assertAccepted(Command command, DomainEvent... events) throws Exception {
        assertEquals(new Decision.Accepted(List.of(events)), decisionOn(command));
    }

    private Decision decisionOn(Command command) throws Exception {
        var answer = post(command.getClass().getSimpleName(), new String(Json.write((Object) command)));
        assertEquals(200, answer.statusCode(), () -> new String(answer.body()));
        return Json.readDecision(answer.body());
    }

    private HttpResponse<byte[]> post(String command, String json) throws Exception {
        return http.send(HttpRequest.newBuilder(uri("/commands/" + command))
                .POST(HttpRequest.BodyPublishers.ofString(json)).build(), BodyHandlers.ofByteArray());
    }

    private byte[] get(String path, int status) throws Exception {
        var answer = http.send(HttpRequest.newBuilder(uri(path)).build(), BodyHandlers.ofByteArray());
        assertEquals(status, answer.statusCode(), path);
        return answer.body();
    }

    private int statusOf(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(uri(path)).build(), BodyHandlers.discarding()).statusCode();
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + api.port() + path);
    }

    /**
     * {@link CommandBus} that fails a command whenever there is a failure for it.
     */
    private record FailingCommandBus(CommandBus bus, Supplier<Throwable> failures) implements CommandBus {

        @Override
        public CompletableFuture<CommandResultMessage> dispatch(CommandMessage command, ProcessingContext context) {
            Throwable failure = failures.get();
            return failure == null ? bus.dispatch(command, context) : CompletableFuture.failedFuture(failure);
        }

        @Override
        public FailingCommandBus subscribe(QualifiedName name, CommandHandler handler) {
            bus.subscribe(name, handler);
            return this;
        }

        @Override
        public void describeTo(ComponentDescriptor descriptor) {
            descriptor.describeWrapperOf(bus);
        }
    }
}
