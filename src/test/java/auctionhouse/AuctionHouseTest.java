package auctionhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import auctionhouse.projections.OpenAuctions.OpenAuction;
import auctionhouse.rules.Command;
import auctionhouse.rules.Command.PlaceBid;
import auctionhouse.rules.Command.RegisterItem;
import auctionhouse.rules.Command.RegisterParticipant;
import auctionhouse.rules.Decision;
import auctionhouse.rules.DomainEvent.*;
import auctionhouse.rules.Refusal;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.axonframework.eventsourcing.eventstore.AppendEventsTransactionRejectedException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class AuctionHouseTest {

    static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");
    static final Instant CLOSING = NOW.plusSeconds(60);

    static final MeetingClock CLOCK = new MeetingClock();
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
    void of_two_bids_decided_at_once_on_an_auction_one_is_stored() throws Exception {
        UUID auction = openAuction(100);

        assertOneIsStored(decideAtOnce(
                new PlaceBid(auction, register(500), 150), new PlaceBid(auction, register(500), 160)));
    }

    @Test
    void a_bidder_cannot_spend_the_same_money_on_two_auctions_at_once() throws Exception {
        UUID bob = register(100);

        assertOneIsStored(decideAtOnce(
                new PlaceBid(openAuction(1), bob, 100), new PlaceBid(openAuction(1), bob, 100)));
    }

    @Test
    void bids_that_have_nothing_in_common_do_not_conflict() throws Exception {
        for (var decision : decideAtOnce(
                new PlaceBid(openAuction(1), register(100), 10), new PlaceBid(openAuction(1), register(100), 10))) {
            assertInstanceOf(Decision.Accepted.class, decision.join());
        }
    }

    @Test
    void shows_who_leads_an_open_auction() {
        UUID auction = openAuction(100);
        UUID bob = register(500);
        eventually(new OpenAuction(auction, CLOSING, 100, 0, null), auction, house);

        send(new PlaceBid(auction, bob, 150));

        eventually(new OpenAuction(auction, CLOSING, 100, 150, bob), auction, house);
    }

    @Test
    void remembers_everything_after_a_restart() {
        UUID auction = openAuction(100);
        UUID bob = register(500);
        send(new PlaceBid(auction, bob, 150));

        try (var restarted = new AuctionHouse(TestServer.address(), CLOCK)) {
            assertEquals(Decision.refuse(Refusal.ALREADY_LEADING),
                    restarted.send(new PlaceBid(auction, bob, 200)).orTimeout(15, TimeUnit.SECONDS).join());
            eventually(new OpenAuction(auction, CLOSING, 100, 150, bob), auction, restarted);
        }
    }

    static Decision send(Command command) {
        return house.send(command).orTimeout(15, TimeUnit.SECONDS).join();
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
        UUID seller = register(1);
        UUID item = UUID.randomUUID();
        UUID auction = UUID.randomUUID();
        send(new RegisterItem(item, seller, "item"));
        send(new Command.OpenAuction(auction, item, seller, minimumPrice, CLOSING));
        return auction;
    }

    /** Sends two bids, and lets neither be decided before the events of both were read. */
    static List<CompletableFuture<Decision>> decideAtOnce(PlaceBid one, PlaceBid other) throws Exception {
        CLOCK.meeting = new CyclicBarrier(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> house.send(one));
            var second = threads.submit(() -> house.send(other));
            var decisions = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            decisions.forEach(decision -> decision.orTimeout(15, TimeUnit.SECONDS).exceptionally(failure -> null).join());
            return decisions;
        } finally {
            CLOCK.meeting = null;
        }
    }

    static void assertOneIsStored(List<CompletableFuture<Decision>> decisions) {
        assertEquals(1, decisions.stream().filter(CompletableFuture::isCompletedExceptionally).count(), "one is rejected");
        for (var decision : decisions) {
            if (decision.isCompletedExceptionally()) {
                assertInstanceOf(AppendEventsTransactionRejectedException.class, decision.exceptionNow());
            } else {
                assertInstanceOf(Decision.Accepted.class, decision.join());
            }
        }
    }

    static void eventually(OpenAuction expected, UUID auction, AuctionHouse house) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        while (!house.openAuctions().find(auction).equals(Optional.of(expected)) && Instant.now().isBefore(deadline)) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        assertEquals(Optional.of(expected), house.openAuctions().find(auction));
    }

    /** Always tells the same time. During a meeting, it tells nobody before all have asked. */
    static final class MeetingClock implements InstantSource {
        volatile CyclicBarrier meeting;

        @Override
        public Instant instant() {
            var barrier = meeting;
            if (barrier != null) {
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException("the other command was not decided at the same time", e);
                }
            }
            return NOW;
        }
    }
}
