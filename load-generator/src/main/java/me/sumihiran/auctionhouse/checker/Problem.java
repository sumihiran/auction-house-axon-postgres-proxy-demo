package me.sumihiran.auctionhouse.checker;

/**
 * Something in a store or a projection that can't be right.
 *
 * @param promise the promise that is broken
 * @param description what is wrong, and with which event
 */
public record Problem(Promise promise, String description) {

    /**
     * The promises that have to hold after every run, on any server.
     */
    public enum Promise {
        /**
         * Nobody's leading bids and purchases ever came to more than their money.
         */
        MONEY_IS_SPENT_ONCE,

        /**
         * An item has one owner, who alone can sell it, and is in one open auction at most.
         */
        AN_ITEM_IS_IN_ONE_PLACE,

        /**
         * Every bid is higher than the last, and an auction is closed once, at its highest bid.
         */
        THE_HIGHEST_BID_WINS,

        /**
         * An email address has one holder at most.
         */
        AN_ADDRESS_HAS_ONE_HOLDER,

        /**
         * Events are only about participants, items, and auctions that exist.
         */
        NOTHING_IS_UNKNOWN,

        /**
         * The events of accepted commands are stored once, and no others are.
         */
        COMMANDS_ARE_STORED_ONCE,

        /**
         * The projections show what the events add up to.
         */
        PROJECTIONS_ARE_RIGHT
    }
}
