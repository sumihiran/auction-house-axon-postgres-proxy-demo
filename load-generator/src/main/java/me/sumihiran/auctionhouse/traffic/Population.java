package me.sumihiran.auctionhouse.traffic;

import java.util.List;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * The participants and items that exist when a run starts, with no item up for auction.
 *
 * @param participants the identifiers of all participants
 * @param items all items with their owners
 */
record Population(List<UUID> participants, List<Item> items) {

    record Item(UUID id, UUID owner) {}

    static String email(UUID participant) {
        return participant + "@example.com";
    }

    UUID anyone(RandomGenerator random) {
        return participants.get(random.nextInt(participants.size()));
    }

    /**
     * Pick a bidder at random. The first tenth of the participants make half the bids.
     */
    UUID bidder(RandomGenerator random) {
        return participants.get(bidder(participants.size(), random));
    }

    static int bidder(int participants, RandomGenerator random) {
        int busy = participants / 10;
        return random.nextBoolean() ? random.nextInt(busy) : random.nextInt(busy, participants);
    }
}
