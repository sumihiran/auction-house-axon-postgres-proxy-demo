package me.sumihiran.auctionhouse.projections;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionClosedUnsold;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionOpened;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionSettled;
import me.sumihiran.auctionhouse.rules.DomainEvent.BidPlaced;
import org.axonframework.messaging.eventhandling.annotation.EventHandler;

/**
 * Projection of the auctions that are open, each with its leading bid.
 *
 * <p>Kept in memory, and a little behind the events.
 */
public class OpenAuctions {

    /**
     * An auction that has not been closed.
     *
     * @param auction the identifier of the auction
     * @param closesAt the time from which bids are refused
     * @param minimumPrice the lowest amount a first bid may have
     * @param leadingBid the amount to beat, or 0 if there is no bid
     * @param leader the participant who placed the leading bid, or {@code null} if there is none
     */
    public record OpenAuction(UUID auction, Instant closesAt, long minimumPrice, long leadingBid, UUID leader) {}

    private final Map<UUID, OpenAuction> auctions = new ConcurrentHashMap<>();

    /**
     * Find an open auction.
     *
     * @param auction the auction to look for
     * @return the auction, or an empty {@code Optional} if it isn't open
     */
    public Optional<OpenAuction> find(UUID auction) {
        return Optional.ofNullable(auctions.get(auction));
    }

    /**
     * Return a copy of all open auctions at this moment, by identifier.
     */
    public Map<UUID, OpenAuction> all() {
        return Map.copyOf(auctions);
    }

    /**
     * Return the auctions whose closing time has come, but which still have to be closed.
     *
     * @param time the time to compare the closing times with
     * @return the auctions, in no particular order
     */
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
