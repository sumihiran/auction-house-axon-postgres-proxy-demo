package auctionhouse.projections;

import auctionhouse.rules.DomainEvent.AuctionClosedUnsold;
import auctionhouse.rules.DomainEvent.AuctionOpened;
import auctionhouse.rules.DomainEvent.AuctionSettled;
import auctionhouse.rules.DomainEvent.BidPlaced;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.axonframework.messaging.eventhandling.annotation.EventHandler;

/** The auctions that are open, each with its leading bid. Kept in memory, and a little behind the events. */
public class OpenAuctions {

    /**
     * An auction that takes bids.
     *
     * @param leadingBid the amount to beat, or 0 if there is no bid
     * @param leader     who placed the leading bid, or {@code null} if there is none
     */
    public record OpenAuction(UUID auction, Instant closesAt, long minimumPrice, long leadingBid, UUID leader) {}

    private final Map<UUID, OpenAuction> auctions = new ConcurrentHashMap<>();

    public Optional<OpenAuction> find(UUID auction) {
        return Optional.ofNullable(auctions.get(auction));
    }

    /** All open auctions at this moment. */
    public Map<UUID, OpenAuction> all() {
        return Map.copyOf(auctions);
    }

    /** The auctions that are over at a time, and still have to be closed. */
    public Stream<OpenAuction> overBy(Instant time) {
        return auctions.values().stream().filter(auction -> !time.isBefore(auction.closesAt()));
    }

    @EventHandler
    void on(AuctionOpened event) {
        auctions.put(event.auction(),
                new OpenAuction(event.auction(), event.closesAt(), event.minimumPrice(), 0, null));
    }

    @EventHandler
    void on(BidPlaced event) {
        auctions.computeIfPresent(event.auction(), (id, auction) -> new OpenAuction(
                id, auction.closesAt(), auction.minimumPrice(), event.amount(), event.bidder()));
    }

    @EventHandler
    void on(AuctionSettled event) {
        auctions.remove(event.auction());
    }

    @EventHandler
    void on(AuctionClosedUnsold event) {
        auctions.remove(event.auction());
    }
}
