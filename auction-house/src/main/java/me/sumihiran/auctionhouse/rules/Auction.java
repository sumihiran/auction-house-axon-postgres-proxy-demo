package me.sumihiran.auctionhouse.rules;

import java.time.Instant;
import java.util.UUID;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionClosedUnsold;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionOpened;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionSettled;
import me.sumihiran.auctionhouse.rules.DomainEvent.BidPlaced;

/**
 * {@link Model} of a single auction: what it sells, who leads, and whether it is closed.
 */
public final class Auction implements Model {

    private final UUID id;
    private AuctionOpened terms;
    private BidPlaced leadingBid;
    private boolean closed;

    /**
     * Create a new {@code Auction} that has not been opened yet.
     *
     * @param id the auction whose events are taken into account
     */
    public Auction(UUID id) {
        this.id = id;
    }

    boolean isOpened() {
        return terms != null;
    }

    boolean isClosed() {
        return closed;
    }

    boolean hasReachedClosingTime(Instant now) {
        return !now.isBefore(terms.closesAt());
    }

    UUID item() {
        return terms.item();
    }

    UUID seller() {
        return terms.seller();
    }

    /**
     * Return the bid to beat, or {@code null} if there is none.
     */
    BidPlaced leadingBid() {
        return leadingBid;
    }

    /**
     * Return the participant who placed the leading bid, or {@code null} if there is none.
     */
    UUID leader() {
        return leadingBid == null ? null : leadingBid.bidder();
    }

    /**
     * Determine whether the given amount falls short of the minimum price or, once there is a
     * leading bid, fails to exceed it.
     */
    boolean isTooLow(long amount) {
        return leadingBid == null ? amount < terms.minimumPrice() : amount <= leadingBid.amount();
    }

    @Override
    public void apply(DomainEvent event) {
        switch (event) {
            case AuctionOpened opened when opened.auction().equals(id) -> terms = opened;
            case BidPlaced bid when bid.auction().equals(id) -> leadingBid = bid;
            case AuctionSettled settled when settled.auction().equals(id) -> closed = true;
            case AuctionClosedUnsold unsold when unsold.auction().equals(id) -> closed = true;
            default -> {}
        }
    }
}
