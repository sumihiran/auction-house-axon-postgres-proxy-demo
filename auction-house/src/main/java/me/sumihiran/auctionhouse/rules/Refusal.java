package me.sumihiran.auctionhouse.rules;

/**
 * The reasons for which the {@link Rules} refuse a {@link Command}.
 */
public enum Refusal {
    /**
     * Another participant, or the same one, already holds the email address.
     */
    EMAIL_TAKEN,

    /**
     * The participant has not been registered.
     */
    UNKNOWN_PARTICIPANT,

    /**
     * The item has not been registered.
     */
    UNKNOWN_ITEM,

    /**
     * The seller doesn't own the item.
     */
    NOT_THE_OWNER,

    /**
     * The item is for sale in another open auction.
     */
    ALREADY_UP_FOR_AUCTION,

    /**
     * The auction has not been opened.
     */
    UNKNOWN_AUCTION,

    /**
     * The auction is closed, or its closing time has come.
     */
    AUCTION_OVER,

    /**
     * The bidder is the one who sells the item.
     */
    BIDDER_IS_SELLER,

    /**
     * The bidder already has the leading bid.
     */
    ALREADY_LEADING,

    /**
     * The bid is below the minimum price, or not higher than the leading bid.
     */
    BID_TOO_LOW,

    /**
     * The bid exceeds the money that the bidder's leading bids leave available.
     */
    NOT_ENOUGH_MONEY,

    /**
     * The closing time of the auction has not come yet.
     */
    STILL_OPEN
}
