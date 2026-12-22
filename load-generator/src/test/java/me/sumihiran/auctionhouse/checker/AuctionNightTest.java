package me.sumihiran.auctionhouse.checker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import me.sumihiran.auctionhouse.AuctionHouseService;
import me.sumihiran.auctionhouse.TestServer;
import me.sumihiran.auctionhouse.client.AuctionHouseClient;
import me.sumihiran.auctionhouse.client.GivenUpException;
import me.sumihiran.auctionhouse.rules.Command;
import me.sumihiran.auctionhouse.rules.Command.ChangeEmail;
import me.sumihiran.auctionhouse.rules.Command.DepositMoney;
import me.sumihiran.auctionhouse.rules.Command.PlaceBid;
import me.sumihiran.auctionhouse.rules.Command.RegisterItem;
import me.sumihiran.auctionhouse.rules.Command.RegisterParticipant;
import me.sumihiran.auctionhouse.rules.Decision;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionSettled;
import me.sumihiran.auctionhouse.rules.Refusal;
import me.sumihiran.auctionhouse.store.EventLog;
import org.junit.jupiter.api.Test;

/**
 * Integration test in which a few participants bid against each other all at once, until the last
 * auction is closed.
 */
class AuctionNightTest {

    /**
     * Earlier than any closing time in the other tests, whose auctions may be on the same server.
     */
    private static final Instant EVENING = Instant.parse("2026-12-19T20:00:00Z");
    private static final int BIDDERS = 8;
    private static final int AUCTIONS = 5;

    /**
     * Enough for a bid or two, so that bidders run out of money.
     */
    private static final long OPENING_DEPOSIT = 300;

    private final long started = System.nanoTime();
    private final Set<Refusal> refusals = EnumSet.noneOf(Refusal.class);
    private final InstantSource clock = () -> EVENING.plusNanos(System.nanoTime() - started);

    @Test
    void the_store_is_right_after_an_auction_night() throws IOException {
        var record = new CommandRecord();
        try (var log = new EventLog(TestServer.address());
                var service = new AuctionHouseService(TestServer.address(), 0, clock);
                var house = new AuctionHouseClient("http://localhost:" + service.port(), record)) {
            long eventsBefore = log.read(event -> {});
            List<UUID> bidders = IntStream.range(0, BIDDERS).mapToObj(i -> UUID.randomUUID()).toList();
            all(bidders.stream().map(id -> house.send(new RegisterParticipant(id, id + "@example.com", OPENING_DEPOSIT))));
            var auctions = IntStream.range(0, AUCTIONS).mapToObj(i -> openAuction(house, bidders.get(i))).toList();
            for (int round = 0; round < 25; round++) {
                var random = new Random(round);
                int amount = 10 * round;
                all(bidders.stream().map(bidder -> house.send(
                        randomCommand(bidder, auctions.get(random.nextInt(AUCTIONS)), 1 + amount + random.nextInt(20), random))));
            }
            eventually(List.of(), () -> auctions.stream().filter(id -> house.findAuction(id).join().isPresent()).toList());

            var checker = new Checker(eventsBefore);
            var events = new ArrayList<DomainEvent>();
            long eventsAfter = log.read(event -> {
                events.add(event);
                checker.read(event);
            });
            assertEquals(List.<Problem>of(), checker.problems(record));
            eventually(List.of(), () -> checker.problemsOfProjections(house.balances(), house.openAuctions()));

            // Otherwise the night proves nothing.
            assertTrue(house.timings().join().conflicts() > 0, "nobody met");
            assertTrue(refusals.contains(Refusal.NOT_ENOUGH_MONEY), "nobody ran out of money");
            assertEquals(events.size(), eventsAfter);
            var night = events.subList((int) eventsBefore, events.size());
            assertTrue(night.size() > 3 * BIDDERS, () -> "only " + night.size() + " events");
            assertTrue(night.stream().anyMatch(AuctionSettled.class::isInstance), "nothing was sold");
        }
    }

    private static Command randomCommand(UUID bidder, UUID auction, int amount, Random random) {
        return switch (random.nextInt(10)) {
            case 0 -> new DepositMoney(bidder, 100);
            case 1 -> new ChangeEmail(bidder, UUID.randomUUID() + "@example.com");
            default -> new PlaceBid(auction, bidder, amount);
        };
    }

    private UUID openAuction(AuctionHouseClient house, UUID seller) {
        UUID item = UUID.randomUUID();
        UUID auction = UUID.randomUUID();
        join(house.send(new RegisterItem(item, seller, "item")));
        join(house.send(new Command.OpenAuction(auction, item, seller, 1, clock.instant().plusSeconds(2))));
        return auction;
    }

    /**
     * Wait for commands that are on their way together. Conflicts may wear a command out.
     */
    private void all(Stream<CompletableFuture<Decision>> commands) {
        for (var command : commands.toList()) {
            try {
                if (join(command) instanceof Decision.Refused(Refusal reason)) {
                    refusals.add(reason);
                }
            } catch (CompletionException e) {
                if (!(e.getCause() instanceof GivenUpException)) {
                    throw e;
                }
            }
        }
    }

    private static <T> T join(CompletableFuture<T> future) {
        return future.orTimeout(30, TimeUnit.SECONDS).join();
    }

    private static <T> void eventually(T expected, Supplier<? extends T> actual) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        while (!actual.get().equals(expected) && Instant.now().isBefore(deadline)) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        assertEquals(expected, actual.get());
    }
}
