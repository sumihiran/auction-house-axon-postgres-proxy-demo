package me.sumihiran.auctionhouse.traffic;

import java.util.random.RandomGenerator;

/**
 * Generator for invented amounts of money, in cents.
 */
final class Prices {

    private Prices() {}

    static long minimum(RandomGenerator random) {
        return random.nextInt(1_000, 10_001);
    }

    /**
     * Return the amount by which a bid exceeds the leading one.
     */
    static long raise(RandomGenerator random) {
        return random.nextInt(1, 501);
    }
}
