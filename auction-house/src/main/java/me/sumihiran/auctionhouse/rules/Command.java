package me.sumihiran.auctionhouse.rules;

import java.time.Instant;
import java.util.UUID;
import org.axonframework.modelling.annotation.TargetEntityId;

/**
 * A request to change something in the auction house. All amounts are whole cents and greater than
 * zero.
 *
 * <p>The client chooses the identifiers of new participants, items, and auctions. The rules don't
 * check that these are new, because the events a decision reads can't show it.
 *
 * <p>{@code @TargetEntityId} marks what the framework finds those events by.
 */
public sealed interface Command {

    /**
     * Register a participant together with an opening deposit.
     *
     * @param participant the identifier of the new participant
     * @param email the participant's email address, which nobody else may hold
     * @param openingDeposit the money the participant starts with
     */
    record RegisterParticipant(UUID participant, @TargetEntityId String email, long openingDeposit) implements Command {
        public RegisterParticipant {
            requirePositive(openingDeposit);
        }
    }

    /**
     * Replace the email address of a participant.
     *
     * @param participant the participant whose address changes
     * @param newEmail the new address, which nobody may hold
     */
    record ChangeEmail(UUID participant, String newEmail) implements Command {

        /**
         * The key of a change of address, which is decided on the holder of the new address and on
         * the participant.
         *
         * @param participant the participant whose address changes
         * @param newEmail the new address
         */
        public record Target(UUID participant, String newEmail) {}

        /**
         * Return the key that the framework finds the events of this command by.
         */
        @TargetEntityId
        public Target target() {
            return new Target(participant, newEmail);
        }
    }

    /**
     * Add money to the balance of a participant.
     *
     * @param participant the participant to credit
     * @param amount the amount to add
     */
    record DepositMoney(@TargetEntityId UUID participant, long amount) implements Command {
        public DepositMoney {
            requirePositive(amount);
        }
    }

    /**
     * Register an item that its owner can put up for auction.
     *
     * @param item the identifier of the new item
     * @param owner the participant who owns the item
     * @param name what the item is called
     */
    record RegisterItem(UUID item, @TargetEntityId UUID owner, String name) implements Command {}

    /**
     * Put an item up for auction.
     *
     * @param auction the identifier of the new auction
     * @param item the item to sell
     * @param seller the participant who sells the item, and has to own it
     * @param minimumPrice the lowest amount a first bid may have
     * @param closesAt the time from which bids are refused
     */
    record OpenAuction(
            UUID auction, @TargetEntityId UUID item, UUID seller, long minimumPrice, Instant closesAt)
            implements Command {
        public OpenAuction {
            requirePositive(minimumPrice);
        }
    }

    /**
     * Bid on an auction.
     *
     * @param auction the auction to bid on
     * @param bidder the participant who bids
     * @param amount the amount offered, which has to exceed the leading bid
     */
    record PlaceBid(UUID auction, UUID bidder, long amount) implements Command {
        public PlaceBid {
            requirePositive(amount);
        }

        /**
         * The key of a bid, which is decided on its auction and its bidder together.
         *
         * @param auction the auction to bid on
         * @param bidder the participant who bids
         */
        public record Target(UUID auction, UUID bidder) {}

        /**
         * Return the key that the framework finds the events of this command by.
         */
        @TargetEntityId
        public Target target() {
            return new Target(auction, bidder);
        }
    }

    /**
     * Close an auction whose closing time has come, and sell the item to the highest bidder if
     * there is one.
     *
     * @param auction the auction to close
     */
    record SettleAuction(@TargetEntityId UUID auction) implements Command {}

    private static void requirePositive(long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("an amount must be more than zero, not " + amount);
        }
    }
}
