package me.sumihiran.auctionhouse.commands;

import java.util.UUID;
import me.sumihiran.auctionhouse.rules.Auction;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionClosedUnsold;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionOpened;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionSettled;
import me.sumihiran.auctionhouse.rules.DomainEvent.BidPlaced;
import org.axonframework.eventsourcing.annotation.EventCriteriaBuilder;
import org.axonframework.eventsourcing.annotation.EventSourcedEntity;
import org.axonframework.eventsourcing.annotation.EventSourcingHandler;
import org.axonframework.eventsourcing.annotation.reflection.EntityCreator;
import org.axonframework.eventsourcing.annotation.reflection.InjectEntityId;
import org.axonframework.messaging.eventstreaming.EventCriteria;

/**
 * The state that settling an auction is decided on: the auction alone.
 *
 * <p>The winner's money is already reserved, and paying the seller can't break a rule. A busy
 * participant therefore never delays a settlement.
 */
@EventSourcedEntity
public class SettlementState {

    final Auction auction;

    /**
     * Create the state before any event has been read.
     *
     * @param auction the auction to close
     */
    @EntityCreator
    public SettlementState(@InjectEntityId UUID auction) {
        this.auction = new Auction(auction);
    }

    /**
     * Select all events of the auction.
     *
     * @param auction the auction to close
     * @return the criteria
     */
    @EventCriteriaBuilder
    public static EventCriteria criteria(UUID auction) {
        return Criteria.tagged("auction", auction,
                AuctionOpened.class, BidPlaced.class, AuctionSettled.class, AuctionClosedUnsold.class);
    }

    @EventSourcingHandler
    void on(AuctionOpened event) {
        auction.apply(event);
    }

    @EventSourcingHandler
    void on(BidPlaced event) {
        auction.apply(event);
    }

    @EventSourcingHandler
    void on(AuctionSettled event) {
        auction.apply(event);
    }

    @EventSourcingHandler
    void on(AuctionClosedUnsold event) {
        auction.apply(event);
    }
}
