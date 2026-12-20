package auctionhouse.traffic;

import auctionhouse.rules.Command;
import auctionhouse.rules.Command.ChangeEmail;
import auctionhouse.rules.Command.DepositMoney;
import auctionhouse.rules.Command.OpenAuction;
import auctionhouse.rules.Command.RegisterItem;
import auctionhouse.rules.Command.RegisterParticipant;
import auctionhouse.traffic.Population.Item;
import auctionhouse.traffic.Step.Bid;
import auctionhouse.traffic.Step.Send;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Who does what and when during a run. It depends on the profile alone and not on how the server
 * does, so every server gets the same work.
 *
 * <p>It has no end. Steps come at even intervals, whether or not the steps before them are done.
 */
final class Plan {

    // Per second. Bids make up the rest.
    private static final double DEPOSITS = 13;
    private static final double NEW_ITEMS = 10;
    private static final double NEW_PARTICIPANTS = 2;
    private static final double EMAIL_CHANGES = 1;

    private static final double TAKEN_ADDRESSES = 0.05;
    /** One auction in so many is a headline. Together they get the share of bids below. */
    private static final int HEADLINE_EVERY = 100;
    private static final double HEADLINE_BIDS = 0.1;
    /** How long after an auction is opened the first bid comes. */
    private static final Duration HEAD_START = Duration.ofSeconds(1);

    private final Profile profile;
    private final Population population;
    private final Instant start;
    private final Random random;
    private final double rate;
    private final Iterator<Item> unusedItems;
    private final Map<UUID, String> changedEmails = new HashMap<>();
    private final Lane headlines = new Lane();
    private final Lane others = new Lane();
    private final List<OpenAuction> openAtStart = new ArrayList<>();
    private long auctions;
    private long steps;

    Plan(Profile profile, Population population, Instant start) {
        this.profile = profile;
        this.population = population;
        this.start = start;
        random = new Random(profile.seed());
        // The application settles the auctions itself.
        rate = profile.commandsPerSecond() - profile.auctionsPerSecond();
        if (bidsPerSecond() <= 0) {
            throw new IllegalArgumentException("no bids are left at " + profile.commandsPerSecond() + " commands a second");
        }
        // Nobody sells an item that changes hands during the run, so its owner is known now.
        var items = new ArrayList<>(population.items());
        Collections.shuffle(items, random);
        unusedItems = items.iterator();
        for (int i = 1; i <= profile.openAuctions(); i++) {
            Duration end = profile.auctionLength().multipliedBy(i).dividedBy(profile.openAuctions());
            openAtStart.add(openAuction(HEAD_START.negated(), end));
        }
    }

    Instant start() {
        return start;
    }

    /** Auctions to open before the start. They end one after the other, as if opened in turn. */
    List<OpenAuction> openAtStart() {
        return openAtStart;
    }

    Step next() {
        var due = Duration.ofNanos((long) (steps++ * 1e9 / rate));
        double kind = random.nextDouble() * rate;
        if ((kind -= profile.auctionsPerSecond()) < 0) {
            return new Send(due, openAuction(due, due.plus(profile.auctionLength())));
        } else if ((kind -= DEPOSITS) < 0) {
            return new Send(due, new DepositMoney(population.anyone(random), Prices.minimum(random)));
        } else if ((kind -= NEW_ITEMS) < 0) {
            return new Send(due, new RegisterItem(newId(), population.anyone(random), "new item"));
        } else if ((kind -= NEW_PARTICIPANTS) < 0) {
            UUID id = newId();
            String email = random.nextDouble() < TAKEN_ADDRESSES ? emailOf(population.anyone(random)) : Population.email(id);
            return new Send(due, new RegisterParticipant(id, email, profile.openingDeposit()));
        } else if ((kind -= EMAIL_CHANGES) < 0) {
            UUID participant = population.anyone(random);
            String email = Population.email(newId());
            changedEmails.put(participant, email);
            return new Send(due, new ChangeEmail(participant, email));
        }
        return bid(due);
    }

    private Bid bid(Duration due) {
        Lane lane = random.nextDouble() < HEADLINE_BIDS && headlines.isOpen(due) ? headlines : others;
        Slot auction = lane.any(due);
        UUID bidder;
        do {
            bidder = population.bidder(random);
        } while (bidder.equals(auction.terms.seller()));
        return new Bid(due, auction.terms.auction(), bidder, auction.terms.minimumPrice(), Prices.raise(random));
    }

    private OpenAuction openAuction(Duration opened, Duration end) {
        if (!unusedItems.hasNext()) {
            throw new IllegalStateException("every item was sold; the profile has too few for such a long run");
        }
        Item item = unusedItems.next();
        var terms = new OpenAuction(newId(), item.id(), item.owner(), Prices.minimum(random), start.plus(end));
        (auctions++ % HEADLINE_EVERY == 0 ? headlines : others).slots.add(new Slot(terms, opened.plus(HEAD_START), end));
        return terms;
    }

    private double bidsPerSecond() {
        return rate - profile.auctionsPerSecond() - DEPOSITS - NEW_ITEMS - NEW_PARTICIPANTS - EMAIL_CHANGES;
    }

    private String emailOf(UUID participant) {
        return changedEmails.getOrDefault(participant, Population.email(participant));
    }

    private UUID newId() {
        return new UUID(random.nextLong(), random.nextLong());
    }

    /** An auction, and the time during which it gets bids. */
    private record Slot(OpenAuction terms, Duration from, Duration until) {}

    /** Auctions in the order they open, which is also the order they end. */
    private final class Lane {
        private final List<Slot> slots = new ArrayList<>();
        private int firstOpen;
        private int firstNotYetOpen;

        boolean isOpen(Duration now) {
            while (firstOpen < slots.size() && slots.get(firstOpen).until.compareTo(now) <= 0) {
                firstOpen++;
            }
            while (firstNotYetOpen < slots.size() && slots.get(firstNotYetOpen).from.compareTo(now) <= 0) {
                firstNotYetOpen++;
            }
            return firstOpen < firstNotYetOpen;
        }

        Slot any(Duration now) {
            if (!isOpen(now)) {
                throw new IllegalStateException("no auction is open at " + now);
            }
            return slots.get(random.nextInt(firstOpen, firstNotYetOpen));
        }
    }
}
