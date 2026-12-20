package auctionhouse.rules;

/** Why the rules refuse a command. */
public enum Refusal {
    EMAIL_TAKEN,
    UNKNOWN_PARTICIPANT,
    UNKNOWN_ITEM,
    NOT_THE_OWNER,
    ALREADY_UP_FOR_AUCTION,
    UNKNOWN_AUCTION,
    AUCTION_OVER,
    BIDDER_IS_SELLER,
    ALREADY_LEADING,
    BID_TOO_LOW,
    NOT_ENOUGH_MONEY,
    STILL_OPEN
}
