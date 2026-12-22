package me.sumihiran.auctionhouse.traffic;

import java.time.Duration;
import java.util.UUID;
import me.sumihiran.auctionhouse.rules.Command;

/**
 * Something that a {@link Plan} has happen at a fixed time after the start.
 */
sealed interface Step {

    /**
     * Return when this step is due, counted from the start.
     */
    Duration due();

    /**
     * Send a command that is known in advance.
     *
     * @param due when to send it, counted from the start
     * @param command the command to send
     */
    record Send(Duration due, Command command) implements Step {}

    /**
     * Bid more than the leader that the application shows at that moment.
     *
     * <p>The amount therefore depends on how far the application's projection is.
     *
     * @param due when to bid, counted from the start
     * @param auction the auction to bid on
     * @param bidder the participant who bids
     * @param minimumPrice the amount to bid if nobody leads
     * @param raise the amount to add to the leading bid
     */
    record Bid(Duration due, UUID auction, UUID bidder, long minimumPrice, long raise) implements Step {}
}
