package auctionhouse.commands;

import auctionhouse.rules.DomainEvent.AuctionClosedUnsold;
import auctionhouse.rules.DomainEvent.AuctionOpened;
import auctionhouse.rules.DomainEvent.AuctionSettled;
import auctionhouse.rules.DomainEvent.ItemRegistered;
import auctionhouse.rules.Item;
import java.util.UUID;
import org.axonframework.eventsourcing.annotation.EventCriteriaBuilder;
import org.axonframework.eventsourcing.annotation.EventSourcedEntity;
import org.axonframework.eventsourcing.annotation.EventSourcingHandler;
import org.axonframework.eventsourcing.annotation.reflection.EntityCreator;
import org.axonframework.eventsourcing.annotation.reflection.InjectEntityId;
import org.axonframework.messaging.eventstreaming.EventCriteria;

/** What opening an auction is decided on: who owns the item, and whether it is up for auction. */
@EventSourcedEntity
public class ItemState {

    final Item item;

    @EntityCreator
    public ItemState(@InjectEntityId UUID item) {
        this.item = new Item(item);
    }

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
