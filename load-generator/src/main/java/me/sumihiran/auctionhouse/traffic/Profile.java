package me.sumihiran.auctionhouse.traffic;

import java.time.Duration;

/**
 * Size of the store before a run, and of the auctions during it.
 *
 * @param seed decides who does what and when; the same seed gives the same plan
 * @param participants the number of participants, of whom a tenth make half the bids
 * @param items the number of items registered before the run
 * @param finishedAuctions the number of auctions held before the run
 * @param bidsPerFinished the number of bids on each finished auction
 * @param openAuctions the number of auctions open at any time during the run
 * @param auctionLength how long each auction is open
 * @param openingDeposit the money each participant starts with, in cents
 */
public record Profile(
        long seed, int participants, int items, int finishedAuctions, int bidsPerFinished,
        int openAuctions, Duration auctionLength, long openingDeposit) {

    /**
     * Create the standard profile: about a million events stored, and 1,000 open auctions.
     */
    public static Profile standard() {
        return new Profile(
                1, 20_000, 50_000, 45_000, 20, 1_000, Duration.ofSeconds(60), 200_000);
    }

    /**
     * Return the number of auctions opened in a second, which is also the number that end.
     */
    double auctionsPerSecond() {
        return openAuctions * 1e9 / auctionLength.toNanos();
    }
}
