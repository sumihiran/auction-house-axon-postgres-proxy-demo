package me.sumihiran.auctionhouse.rules;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionSettled;
import me.sumihiran.auctionhouse.rules.DomainEvent.BidPlaced;
import me.sumihiran.auctionhouse.rules.DomainEvent.MoneyDeposited;

/**
 * {@link Model} of a participant's money, and of how much of it their leading bids reserve.
 */
public final class Wallet implements Model {

    private final UUID owner;
    private final Map<UUID, Long> reservedByAuction = new HashMap<>();
    private long available;

    /**
     * Create a new {@code Wallet} that is empty.
     *
     * @param owner the participant whose events are taken into account
     */
    public Wallet(UUID owner) {
        this.owner = owner;
    }

    /**
     * Return the money the participant can bid with: all they have, less what their leading bids
     * reserve.
     */
    long available() {
        return available;
    }

    @Override
    public void apply(DomainEvent event) {
        switch (event) {
            case MoneyDeposited deposited when deposited.participant().equals(owner) -> available += deposited.amount();
            case BidPlaced bid when bid.bidder().equals(owner) -> {
                reservedByAuction.put(bid.auction(), bid.amount());
                available -= bid.amount();
            }
            case BidPlaced bid when owner.equals(bid.previousBidder()) -> release(bid.auction());
            case AuctionSettled settled when settled.winner().equals(owner) -> {
                release(settled.auction());
                available -= settled.price();
            }
            case AuctionSettled settled when settled.seller().equals(owner) -> available += settled.price();
            default -> {}
        }
    }

    private void release(UUID auction) {
        available += reservedByAuction.remove(auction);
    }
}
