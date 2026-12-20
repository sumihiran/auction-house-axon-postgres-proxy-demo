package auctionhouse.traffic;

import auctionhouse.rules.Command;
import java.time.Duration;
import java.util.UUID;

/** Something the plan has happen at a fixed time after the start. */
sealed interface Step {

    Duration due();

    /** Sends a command that is known in advance. */
    record Send(Duration due, Command command) implements Step {}

    /**
     * Bids more than the leader the application shows at that moment, so the amount depends on how
     * far its projection is.
     */
    record Bid(Duration due, UUID auction, UUID bidder, long minimumPrice, long raise) implements Step {}
}
