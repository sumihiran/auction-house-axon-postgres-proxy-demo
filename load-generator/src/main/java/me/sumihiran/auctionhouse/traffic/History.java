package me.sumihiran.auctionhouse.traffic;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionOpened;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionSettled;
import me.sumihiran.auctionhouse.rules.DomainEvent.BidPlaced;
import me.sumihiran.auctionhouse.rules.DomainEvent.ItemRegistered;
import me.sumihiran.auctionhouse.rules.DomainEvent.MoneyDeposited;
import me.sumihiran.auctionhouse.rules.DomainEvent.ParticipantRegistered;
import me.sumihiran.auctionhouse.traffic.Population.Item;

/**
 * Generator for the events of auctions that were held before a run.
 *
 * <p>The events could all have come from commands, which the checker verifies, but sending a
 * million commands would take far longer.
 */
final class History {

    private static final Instant LONG_AGO = Instant.parse("2026-01-01T00:00:00Z");

    private final Profile profile;
    private final Consumer<DomainEvent> store;
    private final RandomGenerator random;
    private final List<UUID> participants;
    private final List<UUID> items;
    private final int[] owners;
    private final boolean[] upForAuction;
    private final long[] available;

    private History(Profile profile, Consumer<DomainEvent> store) {
        this.profile = profile;
        this.store = store;
        random = new SplittableRandom(profile.seed());
        participants = Stream.generate(this::newId).limit(profile.participants()).toList();
        items = Stream.generate(this::newId).limit(profile.items()).toList();
        owners = IntStream.generate(() -> random.nextInt(profile.participants())).limit(profile.items()).toArray();
        upForAuction = new boolean[profile.items()];
        available = new long[profile.participants()];
        Arrays.fill(available, profile.openingDeposit());
    }

    /**
     * Generate the events in order.
     *
     * @param profile how much to generate
     * @param store takes each event in turn
     * @return the participants and items that exist afterwards
     */
    static Population write(Profile profile, Consumer<DomainEvent> store) {
        var history = new History(profile, store);
        history.register();
        history.holdAuctions();
        return new Population(history.participants, IntStream.range(0, profile.items())
                .mapToObj(i -> new Item(history.items.get(i), history.participants.get(history.owners[i])))
                .toList());
    }

    private void register() {
        for (UUID participant : participants) {
            store.accept(new ParticipantRegistered(participant, Population.email(participant)));
            store.accept(new MoneyDeposited(participant, profile.openingDeposit()));
        }
        for (int i = 0; i < items.size(); i++) {
            store.accept(new ItemRegistered(items.get(i), participants.get(owners[i]), "item " + i));
        }
    }

    /**
     * Hold all auctions, with as many open side by side as during a run.
     */
    private void holdAuctions() {
        var open = new ArrayList<Running>();
        int opened = 0;
        while (opened < profile.finishedAuctions() || !open.isEmpty()) {
            if (opened < profile.finishedAuctions() && open.size() < profile.openAuctions()) {
                open.add(open(opened++));
                continue;
            }
            int at = random.nextInt(open.size());
            Running auction = open.get(at);
            if (auction.bids < profile.bidsPerFinished()) {
                bid(auction);
            } else {
                settle(auction);
                open.set(at, open.getLast());
                open.removeLast();
            }
        }
    }

    private Running open(int number) {
        int item;
        do {
            item = random.nextInt(items.size());
        } while (upForAuction[item]);
        upForAuction[item] = true;
        var auction = new Running(newId(), item, Prices.minimum(random));
        store.accept(new AuctionOpened(auction.id, items.get(item), participants.get(owners[item]), auction.minimumPrice,
                LONG_AGO.plusSeconds(number)));
        return auction;
    }

    private void bid(Running auction) {
        long amount = auction.leader < 0 ? auction.minimumPrice : auction.amount + Prices.raise(random);
        int bidder;
        int tries = 0;
        do {
            if (++tries > 10_000) {
                throw new IllegalStateException("nobody can pay " + amount + "; the opening deposit is too small");
            }
            bidder = Population.bidder(participants.size(), random);
        } while (bidder == owners[auction.item] || bidder == auction.leader || available[bidder] < amount);
        UUID previous = null;
        if (auction.leader >= 0) {
            available[auction.leader] += auction.amount;
            previous = participants.get(auction.leader);
        }
        available[bidder] -= amount;
        auction.leader = bidder;
        auction.amount = amount;
        auction.bids++;
        store.accept(new BidPlaced(auction.id, participants.get(bidder), amount, previous));
    }

    private void settle(Running auction) {
        int seller = owners[auction.item];
        available[seller] += auction.amount;
        owners[auction.item] = auction.leader;
        upForAuction[auction.item] = false;
        store.accept(new AuctionSettled(auction.id, items.get(auction.item), participants.get(seller),
                participants.get(auction.leader), auction.amount));
    }

    private UUID newId() {
        return new UUID(random.nextLong(), random.nextLong());
    }

    private static final class Running {
        final UUID id;
        final int item;
        final long minimumPrice;
        int leader = -1;
        long amount;
        int bids;

        Running(UUID id, int item, long minimumPrice) {
            this.id = id;
            this.item = item;
            this.minimumPrice = minimumPrice;
        }
    }
}
