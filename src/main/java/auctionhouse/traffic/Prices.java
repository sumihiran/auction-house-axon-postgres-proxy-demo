package auctionhouse.traffic;

import java.util.random.RandomGenerator;

/** Invented amounts, in cents. */
final class Prices {

    private Prices() {}

    static long minimum(RandomGenerator random) {
        return random.nextInt(1_000, 10_001);
    }

    /** How much more than the leader someone bids. */
    static long raise(RandomGenerator random) {
        return random.nextInt(1, 501);
    }
}
