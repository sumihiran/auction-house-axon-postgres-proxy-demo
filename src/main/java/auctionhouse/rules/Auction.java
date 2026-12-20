package auctionhouse.rules;

import auctionhouse.rules.DomainEvent.AuctionClosedUnsold;
import auctionhouse.rules.DomainEvent.AuctionOpened;
import auctionhouse.rules.DomainEvent.AuctionSettled;
import auctionhouse.rules.DomainEvent.BidPlaced;
import java.time.Instant;
import java.util.UUID;

/** One auction: what it sells, who leads, and whether it is closed. */
public final class Auction implements Model {

    private final UUID id;
    private AuctionOpened terms;
    private BidPlaced leadingBid;
    private boolean closed;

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

    /** The bid to beat, or {@code null} if there is none. */
    BidPlaced leadingBid() {
        return leadingBid;
    }

    /** Who leads, or {@code null} if nobody does. */
    UUID leader() {
        return leadingBid == null ? null : leadingBid.bidder();
    }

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
