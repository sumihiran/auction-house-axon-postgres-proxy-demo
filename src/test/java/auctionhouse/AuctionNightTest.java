package auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import auctionhouse.checker.Checker;
import auctionhouse.checker.Problem;
import auctionhouse.rules.Command;
import auctionhouse.rules.Command.ChangeEmail;
import auctionhouse.rules.Command.DepositMoney;
import auctionhouse.rules.Command.PlaceBid;
import auctionhouse.rules.Command.RegisterItem;
import auctionhouse.rules.Command.RegisterParticipant;
import auctionhouse.rules.Decision;
import auctionhouse.rules.DomainEvent;
import auctionhouse.rules.DomainEvent.AuctionSettled;
import auctionhouse.rules.Refusal;
import auctionhouse.server.EventLog;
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
import org.axonframework.eventsourcing.eventstore.AppendEventsTransactionRejectedException;
import org.junit.jupiter.api.Test;

/** A few people who bid against each other all at once, until the last auction is closed. */
class AuctionNightTest {

    /** Earlier than any closing time in the other tests, whose auctions may be on the same server. */
    private static final Instant EVENING = Instant.parse("2026-12-19T20:00:00Z");
    private static final int BIDDERS = 8;
    private static final int AUCTIONS = 5;
    /** Enough for a bid or two, so that bidders run out of money. */
    private static final long OPENING_DEPOSIT = 300;

    private final long started = System.nanoTime();
    private final Set<Refusal> refusals = EnumSet.noneOf(Refusal.class);
    private final InstantSource clock = () -> EVENING.plusNanos(System.nanoTime() - started);

    @Test
    void the_store_is_right_after_an_auction_night() {
        try (var log = new EventLog(TestServer.address());
                var house = new AuctionHouse(TestServer.address(), clock)) {
            long eventsBefore = log.read(event -> {});
            List<UUID> bidders = IntStream.range(0, BIDDERS).mapToObj(i -> UUID.randomUUID()).toList();
            List<UUID> auctions;
            try (var _ = new AuctionCloser(house, clock)) {
                all(bidders.stream().map(id -> house.send(new RegisterParticipant(id, id + "@example.com", OPENING_DEPOSIT))));
                auctions = IntStream.range(0, AUCTIONS).mapToObj(i -> openAuction(house, bidders.get(i))).toList();
                for (int round = 0; round < 25; round++) {
                    var random = new Random(round);
                    int amount = 10 * round;
                    all(bidders.stream().map(bidder -> house.send(
                            randomCommand(bidder, auctions.get(random.nextInt(AUCTIONS)), 1 + amount + random.nextInt(20), random))));
                }
                eventually(List.of(), () -> auctions.stream().filter(id -> house.openAuctions().find(id).isPresent()).toList());
            }

            var checker = new Checker(eventsBefore);
            var events = new ArrayList<DomainEvent>();
            long eventsAfter = log.read(event -> {
                events.add(event);
                checker.read(event);
            });
            assertEquals(List.<Problem>of(), checker.problems(house.record()));
            eventually(List.of(), () -> checker.problemsOfProjections(house.balances().all(), house.openAuctions().all()));

            // Otherwise the night proves nothing.
            assertTrue(house.conflicts() > 0, "nobody met");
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

    private UUID openAuction(AuctionHouse house, UUID seller) {
        UUID item = UUID.randomUUID();
        UUID auction = UUID.randomUUID();
        join(house.send(new RegisterItem(item, seller, "item")));
        join(house.send(new Command.OpenAuction(auction, item, seller, 1, clock.instant().plusSeconds(2))));
        return auction;
    }

    /** Waits for commands that are on their way together. Conflicts may wear a command out. */
    private void all(Stream<CompletableFuture<Decision>> commands) {
        for (var command : commands.toList()) {
            try {
                if (join(command) instanceof Decision.Refused(Refusal reason)) {
                    refusals.add(reason);
                }
            } catch (CompletionException e) {
                if (!(e.getCause() instanceof AppendEventsTransactionRejectedException)) {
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
