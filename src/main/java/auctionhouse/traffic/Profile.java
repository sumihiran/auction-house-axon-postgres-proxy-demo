package auctionhouse.traffic;

import java.time.Duration;

/**
 * How much is stored before a run, and what happens during it.
 *
 * @param seed              decides who does what and when; the same seed gives the same plan
 * @param participants      of whom a tenth make half the bids
 * @param items             registered before the run
 * @param finishedAuctions  held before the run
 * @param bidsPerFinished   bids on each finished auction
 * @param openAuctions      open at any time during the run
 * @param auctionLength     how long each is open
 * @param commandsPerSecond all commands of a run, with the settlements the application sends itself
 * @param openingDeposit    what each participant starts with, in cents
 */
public record Profile(
        long seed, int participants, int items, int finishedAuctions, int bidsPerFinished,
        int openAuctions, Duration auctionLength, int commandsPerSecond, long openingDeposit) {

    /** The profile of the comparison: about a million events stored, and 1,000 open auctions. */
    public static Profile standard(int commandsPerSecond) {
        return new Profile(
                1, 20_000, 50_000, 45_000, 20, 1_000, Duration.ofSeconds(60), commandsPerSecond, 200_000);
    }

    /** As many are opened, and as many end. */
    double auctionsPerSecond() {
        return openAuctions * 1e9 / auctionLength.toNanos();
    }
}
