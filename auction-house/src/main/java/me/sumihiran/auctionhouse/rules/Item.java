package me.sumihiran.auctionhouse.rules;

import java.util.UUID;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionClosedUnsold;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionOpened;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionSettled;
import me.sumihiran.auctionhouse.rules.DomainEvent.ItemRegistered;

/**
 * {@link Model} of a single item: who owns it, and whether it is up for auction.
 */
public final class Item implements Model {

    private final UUID id;
    private UUID owner;
    private boolean upForAuction;

    /**
     * Create a new {@code Item} that has not been registered yet.
     *
     * @param id the item whose events are taken into account
     */
    public Item(UUID id) {
        this.id = id;
    }

    boolean isRegistered() {
        return owner != null;
    }

    boolean isOwnedBy(UUID participant) {
        return participant.equals(owner);
    }

    boolean isUpForAuction() {
        return upForAuction;
    }

    @Override
    public void apply(DomainEvent event) {
        switch (event) {
            case ItemRegistered registered when registered.item().equals(id) -> owner = registered.owner();
            case AuctionOpened opened when opened.item().equals(id) -> upForAuction = true;
            case AuctionSettled settled when settled.item().equals(id) -> {
                owner = settled.winner();
                upForAuction = false;
            }
            case AuctionClosedUnsold closed when closed.item().equals(id) -> upForAuction = false;
            default -> {}
        }
    }
}
