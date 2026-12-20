package auctionhouse.rules;

import auctionhouse.rules.DomainEvent.AuctionClosedUnsold;
import auctionhouse.rules.DomainEvent.AuctionOpened;
import auctionhouse.rules.DomainEvent.AuctionSettled;
import auctionhouse.rules.DomainEvent.ItemRegistered;
import java.util.UUID;

/** Who owns an item, and whether it is up for auction. */
public final class Item implements Model {

    private final UUID id;
    private UUID owner;
    private boolean upForAuction;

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
