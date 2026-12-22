package me.sumihiran.auctionhouse.traffic;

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
import me.sumihiran.auctionhouse.rules.Command;
import me.sumihiran.auctionhouse.rules.Command.ChangeEmail;
import me.sumihiran.auctionhouse.rules.Command.DepositMoney;
import me.sumihiran.auctionhouse.rules.Command.OpenAuction;
import me.sumihiran.auctionhouse.rules.Command.RegisterItem;
import me.sumihiran.auctionhouse.rules.Command.RegisterParticipant;
import me.sumihiran.auctionhouse.traffic.Population.Item;
import me.sumihiran.auctionhouse.traffic.Step.Bid;
import me.sumihiran.auctionhouse.traffic.Step.Send;

/**
 * Plan of who does what and when during a run.
 *
 * <p>Depends on the profile and the load alone and not on how the server does, so that every
 * server gets the same work. The steps of a stage come at even intervals, whether or not the steps
 * before them are done. The last stage has no end.
 */
final class Plan {

    // Per second. Bids make up the rest.
    private static final double DEPOSITS = 13;
    private static final double NEW_ITEMS = 10;
    private static final double NEW_PARTICIPANTS = 2;
    private static final double EMAIL_CHANGES = 1;

    private static final double TAKEN_ADDRESSES = 0.05;

    /**
     * One auction in this many is a headline. Together the headlines get the share of bids given
     * by {@link #HEADLINE_BIDS}.
     */
    private static final int HEADLINE_EVERY = 100;
    private static final double HEADLINE_BIDS = 0.1;

    /**
     * The time from the opening of an auction to its first bid.
     */
    private static final Duration HEAD_START = Duration.ofSeconds(1);

    private final Profile profile;
    private final Population population;
    private final Instant start;
    private final Load load;
    private final Random random;
    private final Iterator<Item> unusedItems;
    private final Map<UUID, String> changedEmails = new HashMap<>();
    private final Lane headlines = new Lane();
    private final Lane others = new Lane();
    private final List<OpenAuction> openAtStart = new ArrayList<>();
    private long auctions;
    private int stage;
    private long stepsOfStage;

    /**
     * Create a new {@code Plan}.
     *
     * @param profile the size of the run
     * @param population the participants and items that exist when the run starts
     * @param start the time that the steps are counted from
     * @param load the rate of the commands
     */
    Plan(Profile profile, Population population, Instant start, Load load) {
        this.profile = profile;
        this.population = population;
        this.start = start;
        this.load = load;
        random = new Random(profile.seed());
        double others = 2 * profile.auctionsPerSecond() + DEPOSITS + NEW_ITEMS + NEW_PARTICIPANTS + EMAIL_CHANGES;
        for (var stage : load.stages()) {
            if (stage.commandsPerSecond() <= others) {
                throw new IllegalArgumentException(
                        "no bids are left at " + stage.commandsPerSecond() + " commands a second; the others take " + Math.round(others));
            }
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

    /**
     * Return the auctions to open before the start. They end one after the other, as if opened in
     * turn.
     */
    List<OpenAuction> openAtStart() {
        return openAtStart;
    }

    /**
     * Return the next step, which is due no earlier than the one before.
     */
    Step next() {
        var due = dueInStage();
        if (stage < load.stages().size() - 1 && due.compareTo(load.startOf(stage + 1)) >= 0) {
            stage++;
            stepsOfStage = 0;
            due = dueInStage();
        }
        stepsOfStage++;
        double rate = rate();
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

    private Duration dueInStage() {
        return load.startOf(stage).plusNanos((long) (stepsOfStage * 1e9 / rate()));
    }

    /**
     * Return the steps per second. The auction house settles the auctions itself.
     */
    private double rate() {
        return load.stages().get(stage).commandsPerSecond() - profile.auctionsPerSecond();
    }

    private String emailOf(UUID participant) {
        return changedEmails.getOrDefault(participant, Population.email(participant));
    }

    private UUID newId() {
        return new UUID(random.nextLong(), random.nextLong());
    }

    /**
     * An auction, and the time during which it gets bids.
     */
    private record Slot(OpenAuction terms, Duration from, Duration until) {}

    /**
     * Auctions in the order they open, which is also the order they end.
     */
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
