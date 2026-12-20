package auctionhouse.traffic;

import java.util.List;
import java.util.UUID;
import java.util.random.RandomGenerator;

/** Who and what there is when a run starts. No item is up for auction. */
record Population(List<UUID> participants, List<Item> items) {

    record Item(UUID id, UUID owner) {}

    static String email(UUID participant) {
        return participant + "@example.com";
    }

    UUID anyone(RandomGenerator random) {
        return participants.get(random.nextInt(participants.size()));
    }

    /** Picks a bidder. The first tenth of the participants make half the bids. */
    UUID bidder(RandomGenerator random) {
        return participants.get(bidder(participants.size(), random));
    }

    static int bidder(int participants, RandomGenerator random) {
        int busy = participants / 10;
        return random.nextBoolean() ? random.nextInt(busy) : random.nextInt(busy, participants);
    }
}
