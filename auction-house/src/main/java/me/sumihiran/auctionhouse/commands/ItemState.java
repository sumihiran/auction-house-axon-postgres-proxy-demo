package me.sumihiran.auctionhouse.commands;

import java.util.UUID;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionClosedUnsold;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionOpened;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionSettled;
import me.sumihiran.auctionhouse.rules.DomainEvent.ItemRegistered;
import me.sumihiran.auctionhouse.rules.Item;
import org.axonframework.eventsourcing.annotation.EventCriteriaBuilder;
import org.axonframework.eventsourcing.annotation.EventSourcedEntity;
import org.axonframework.eventsourcing.annotation.EventSourcingHandler;
import org.axonframework.eventsourcing.annotation.reflection.EntityCreator;
import org.axonframework.eventsourcing.annotation.reflection.InjectEntityId;
import org.axonframework.messaging.eventstreaming.EventCriteria;

/**
 * The state that opening an auction is decided on: who owns the item, and whether it is up for
 * auction.
 */
@EventSourcedEntity
public class ItemState {

    final Item item;

    /**
     * Create the state before any event has been read.
     *
     * @param item the item to sell
     */
    @EntityCreator
    public ItemState(@InjectEntityId UUID item) {
        this.item = new Item(item);
    }

    /**
     * Select the registration of the item, and the start and end of its auctions.
     *
     * @param item the item to sell
     * @return the criteria
     */
    @EventCriteriaBuilder
    public static EventCriteria criteria(UUID item) {
        return Criteria.tagged("item", item,
                ItemRegistered.class, AuctionOpened.class, AuctionSettled.class, AuctionClosedUnsold.class);
    }

    @EventSourcingHandler
    void on(ItemRegistered event) {
        item.apply(event);
    }

    @EventSourcingHandler
    void on(AuctionOpened event) {
        item.apply(event);
    }

    @EventSourcingHandler
    void on(AuctionSettled event) {
        item.apply(event);
    }

    @EventSourcingHandler
    void on(AuctionClosedUnsold event) {
        item.apply(event);
    }
}
