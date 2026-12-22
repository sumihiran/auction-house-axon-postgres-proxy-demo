package me.sumihiran.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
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
import me.sumihiran.auctionhouse.rules.DomainEvent.*;
import me.sumihiran.auctionhouse.rules.Refusal;
import me.sumihiran.auctionhouse.server.Relay;
import org.axonframework.eventsourcing.eventstore.AppendEventsTransactionRejectedException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Integration tests for {@link AuctionHouse}, covering every command, conflicts, and a lost
 * connection.
 */
class AuctionHouseTest {

    static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");
    static final Instant CLOSING = NOW.plusSeconds(60);

    static final TestClock CLOCK = new TestClock();
    static AuctionHouse house;

    @BeforeAll
    static void start() {
        house = new AuctionHouse(TestServer.address(), CLOCK);
    }

    @AfterAll
    static void stop() {
        house.close();
    }

    @Test
    void registers_a_participant_once_per_address() {
        UUID alice = UUID.randomUUID();
        assertEquals(Decision.accept(new ParticipantRegistered(alice, email(alice)), new MoneyDeposited(alice, 500)),
                send(new RegisterParticipant(alice, email(alice), 500)));

        assertEquals(Decision.refuse(Refusal.EMAIL_TAKEN),
                send(new RegisterParticipant(UUID.randomUUID(), email(alice), 500)));
    }

    @Test
    void decides_a_bid_on_its_auction_and_its_bidder() {
        UUID auction = openAuction(100);
        UUID bob = register(200);
        UUID carol = register(1_000);

        assertEquals(Decision.accept(new BidPlaced(auction, bob, 150, null)), send(new PlaceBid(auction, bob, 150)));
        assertEquals(Decision.refuse(Refusal.BID_TOO_LOW), send(new PlaceBid(auction, carol, 150)));
        assertEquals(Decision.refuse(Refusal.NOT_ENOUGH_MONEY), send(new PlaceBid(openAuction(1), bob, 51)));
        assertEquals(Decision.accept(new BidPlaced(auction, carol, 151, bob)), send(new PlaceBid(auction, carol, 151)));
        // Carol's bid on the first auction frees Bob's money for the others.
        UUID other = openAuction(1);
        assertEquals(Decision.accept(new BidPlaced(other, bob, 200, null)), send(new PlaceBid(other, bob, 200)));
    }

    @Test
    void an_item_is_in_one_auction_at_a_time() {
        UUID alice = register(1);
        UUID item = UUID.randomUUID();
        send(new RegisterItem(item, alice, "vase"));

        var opened = new Command.OpenAuction(UUID.randomUUID(), item, alice, 100, CLOSING);
        assertEquals(Decision.accept(new AuctionOpened(opened.auction(), item, alice, 100, CLOSING)), send(opened));
        assertEquals(Decision.refuse(Refusal.ALREADY_UP_FOR_AUCTION),
                send(new Command.OpenAuction(UUID.randomUUID(), item, alice, 100, CLOSING)));
        assertEquals(Decision.refuse(Refusal.UNKNOWN_PARTICIPANT),
                send(new RegisterItem(UUID.randomUUID(), UUID.randomUUID(), "clock")));
    }

    @Test
    void changes_an_email_address_and_frees_the_old_one() {
        UUID alice = register(1);
        UUID bob = register(1);
        String newEmail = "new-" + email(alice);

        assertEquals(Decision.refuse(Refusal.EMAIL_TAKEN), send(new ChangeEmail(alice, email(bob))));
        assertEquals(Decision.refuse(Refusal.UNKNOWN_PARTICIPANT), send(new ChangeEmail(UUID.randomUUID(), "x@example.com")));
        assertEquals(Decision.accept(new EmailChanged(alice, email(alice), newEmail)), send(new ChangeEmail(alice, newEmail)));
        assertEquals(Decision.accept(new EmailChanged(bob, email(bob), email(alice))), send(new ChangeEmail(bob, email(alice))));
    }

    @Test
    void a_deposit_can_be_spent() {
        UUID bob = register(10);
        UUID auction = openAuction(50);
        assertEquals(Decision.refuse(Refusal.NOT_ENOUGH_MONEY), send(new PlaceBid(auction, bob, 50)));

        assertEquals(Decision.accept(new MoneyDeposited(bob, 40)), send(new DepositMoney(bob, 40)));

        assertEquals(Decision.accept(new BidPlaced(auction, bob, 50, null)), send(new PlaceBid(auction, bob, 50)));
        assertEquals(Decision.refuse(Refusal.UNKNOWN_PARTICIPANT), send(new DepositMoney(UUID.randomUUID(), 40)));
    }

    @Test
    void settles_an_auction_once_after_its_closing_time() {
        Instant closing = NOW.plusSeconds(40);
        var sold = openAuction(100, closing);
        var unsold = openAuction(100, closing);
        UUID bob = register(500);
        send(new PlaceBid(sold.auction(), bob, 150));
        assertEquals(Decision.refuse(Refusal.STILL_OPEN), send(new SettleAuction(sold.auction())));

        try (var later = new AuctionHouse(TestServer.address(), InstantSource.fixed(closing))) {
            assertEquals(Decision.accept(new AuctionSettled(sold.auction(), sold.item(), sold.seller(), bob, 150)),
                    await(later.send(new SettleAuction(sold.auction()))));
            assertEquals(Decision.accept(), await(later.send(new SettleAuction(sold.auction()))));
            assertEquals(Decision.accept(new AuctionClosedUnsold(unsold.auction(), unsold.item())),
                    await(later.send(new SettleAuction(unsold.auction()))));
        }
        assertEquals(Decision.refuse(Refusal.UNKNOWN_AUCTION), send(new SettleAuction(UUID.randomUUID())));
    }

    @Test
    void closes_auctions_on_time() {
        Instant closing = NOW.plusSeconds(20);
        UUID sold = openAuction(100, closing).auction();
        UUID unsold = openAuction(100, closing).auction();
        UUID stillOpen = openAuction(100, closing.plusMillis(1)).auction();
        send(new PlaceBid(sold, register(500), 150));
        eventually(true, () -> house.openAuctions().find(stillOpen).isPresent());
        var over = house.openAuctions().overBy(closing).map(OpenAuction::auction).toList();
        assertTrue(over.containsAll(List.of(sold, unsold)) && !over.contains(stillOpen));

        InstantSource clock = InstantSource.fixed(closing);
        try (var later = new AuctionHouse(TestServer.address(), clock); var _ = new AuctionCloser(later, clock)) {
            eventually(Optional.empty(), () -> house.openAuctions().find(sold));
            eventually(Optional.empty(), () -> house.openAuctions().find(unsold));
        }
        assertTrue(house.openAuctions().find(stillOpen).isPresent());
    }

    @Test
    void of_two_equal_bids_decided_at_once_the_other_is_decided_again() throws Exception {
        UUID auction = openAuction(100);
        long conflicts = house.conflicts();

        assertOneIsRefused(Refusal.BID_TOO_LOW, decideAtOnce(
                new PlaceBid(auction, register(500), 150), new PlaceBid(auction, register(500), 150)));
        assertEquals(1, house.conflicts() - conflicts);
    }

    @Test
    void a_bidder_cannot_spend_the_same_money_on_two_auctions_at_once() throws Exception {
        UUID bob = register(100);
        long conflicts = house.conflicts();

        assertOneIsRefused(Refusal.NOT_ENOUGH_MONEY, decideAtOnce(
                new PlaceBid(openAuction(1), bob, 100), new PlaceBid(openAuction(1), bob, 100)));
        assertEquals(1, house.conflicts() - conflicts);
    }

    @Test
    void bids_that_have_nothing_in_common_do_not_conflict() throws Exception {
        long conflicts = house.conflicts();

        for (var decision : decideAtOnce(
                new PlaceBid(openAuction(1), register(100), 10), new PlaceBid(openAuction(1), register(100), 10))) {
            assertInstanceOf(Decision.Accepted.class, decision);
        }
        assertEquals(0, house.conflicts() - conflicts);
    }

    @Test
    void gives_up_after_five_more_attempts() {
        UUID auction = openAuction(100);
        UUID bob = register(500);
        long conflicts = house.conflicts();
        var attempts = new AtomicInteger();
        // Whenever the bid is being decided, its bidder's money changes.
        CLOCK.whenAsked = () -> {
            attempts.incrementAndGet();
            CompletableFuture.supplyAsync(() -> send(new DepositMoney(bob, 1))).join();
        };
        try {
            assertInstanceOf(AppendEventsTransactionRejectedException.class,
                    failureOf(house.send(new PlaceBid(auction, bob, 150))));
        } finally {
            CLOCK.whenAsked = () -> {};
        }
        assertEquals(6, attempts.get());
        assertEquals(6, house.conflicts() - conflicts);
        assertEquals(Decision.accept(new BidPlaced(auction, bob, 150, null)), send(new PlaceBid(auction, bob, 150)));
    }

    @Test
    void does_not_try_again_after_a_lost_connection() throws Exception {
        UUID auction = openAuction(100);
        UUID bob = register(500);
        var attempts = new AtomicInteger();
        try (var relay = new Relay(TestServer.address())) {
            // The connection is lost after the events were read, and before the bid is stored.
            InstantSource clock = () -> {
                attempts.incrementAndGet();
                relay.cut();
                return NOW;
            };
            try (var cutOff = new AuctionHouse(relay.address(), clock)) {
                assertFalse(failureOf(cutOff.send(new PlaceBid(auction, bob, 150)))
                        instanceof AppendEventsTransactionRejectedException);
                assertEquals(0, cutOff.conflicts());
            }
        }
        assertEquals(1, attempts.get());
    }

    @Test
    void shows_what_a_participant_can_spend() {
        Instant closing = NOW.plusSeconds(40);
        var auction = openAuction(100, closing);
        UUID bob = register(500);
        UUID carol = register(500);

        send(new PlaceBid(auction.auction(), bob, 150));
        eventually(Optional.of(new Balance(350, 150)), () -> house.balances().find(bob));
        send(new PlaceBid(auction.auction(), carol, 200));
        eventually(Optional.of(new Balance(500, 0)), () -> house.balances().find(bob));
        eventually(Optional.of(new Balance(300, 200)), () -> house.balances().find(carol));

        try (var later = new AuctionHouse(TestServer.address(), InstantSource.fixed(closing))) {
            await(later.send(new SettleAuction(auction.auction())));
        }
        eventually(Optional.of(new Balance(300, 0)), () -> house.balances().find(carol));
        eventually(Optional.of(new Balance(201, 0)), () -> house.balances().find(auction.seller()));
        assertEquals(Optional.empty(), house.balances().find(UUID.randomUUID()));
    }

    @Test
    void shows_who_leads_an_open_auction() {
        UUID auction = openAuction(100);
        UUID bob = register(500);
        eventually(Optional.of(new OpenAuction(auction, CLOSING, 100, 0, null)), () -> house.openAuctions().find(auction));

        send(new PlaceBid(auction, bob, 150));

        eventually(Optional.of(new OpenAuction(auction, CLOSING, 100, 150, bob)), () -> house.openAuctions().find(auction));
    }

    @Test
    void remembers_everything_after_a_restart() {
        UUID auction = openAuction(100);
        UUID bob = register(500);
        send(new PlaceBid(auction, bob, 150));

        try (var restarted = new AuctionHouse(TestServer.address(), CLOCK)) {
            assertEquals(Decision.refuse(Refusal.ALREADY_LEADING),
                    await(restarted.send(new PlaceBid(auction, bob, 200))));
            eventually(Optional.of(new OpenAuction(auction, CLOSING, 100, 150, bob)),
                    () -> restarted.openAuctions().find(auction));
        }
    }

    static Decision send(Command command) {
        return await(house.send(command));
    }

    static Decision await(CompletableFuture<Decision> decision) {
        return decision.orTimeout(15, TimeUnit.SECONDS).join();
    }

    static Throwable failureOf(CompletableFuture<Decision> decision) {
        return assertThrows(CompletionException.class, () -> await(decision)).getCause();
    }

    static UUID register(long money) {
        UUID participant = UUID.randomUUID();
        send(new RegisterParticipant(participant, email(participant), money));
        return participant;
    }

    static String email(UUID participant) {
        return participant + "@example.com";
    }

    static UUID openAuction(long minimumPrice) {
        return openAuction(minimumPrice, CLOSING).auction();
    }

    static Command.OpenAuction openAuction(long minimumPrice, Instant closesAt) {
        UUID seller = register(1);
        UUID item = UUID.randomUUID();
        send(new RegisterItem(item, seller, "item"));
        var opened = new Command.OpenAuction(UUID.randomUUID(), item, seller, minimumPrice, closesAt);
        send(opened);
        return opened;
    }

    /**
     * Send two bids, and let neither be decided before the events of both were read.
     */
    static List<Decision> decideAtOnce(PlaceBid one, PlaceBid other) throws Exception {
        var meeting = new CyclicBarrier(2, () -> CLOCK.whenAsked = () -> {});
        CLOCK.whenAsked = () -> {
            try {
                meeting.await(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("the other command was not decided at the same time", e);
            }
        };
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> house.send(one));
            var second = threads.submit(() -> house.send(other));
            return List.of(await(first.get(15, TimeUnit.SECONDS)), await(second.get(15, TimeUnit.SECONDS)));
        } finally {
            CLOCK.whenAsked = () -> {};
        }
    }

    static void assertOneIsRefused(Refusal reason, List<Decision> decisions) {
        assertEquals(1, decisions.stream().filter(Decision.Accepted.class::isInstance).count(), "one is accepted");
        assertTrue(decisions.contains(Decision.refuse(reason)), () -> "decided " + decisions);
    }

    static <T> void eventually(T expected, Supplier<T> actual) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        while (!actual.get().equals(expected) && Instant.now().isBefore(deadline)) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        assertEquals(expected, actual.get());
    }

    /**
     * Clock that always tells the same time, after doing what a test wants done in the middle of a
     * decision.
     */
    static final class TestClock implements InstantSource {
        volatile Runnable whenAsked = () -> {};

        @Override
        public Instant instant() {
            whenAsked.run();
            return NOW;
        }
    }
}
