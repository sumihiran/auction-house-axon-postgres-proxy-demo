package me.sumihiran.auctionhouse.commands;

import me.sumihiran.auctionhouse.rules.Auction;
import me.sumihiran.auctionhouse.rules.Command.PlaceBid;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionClosedUnsold;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionOpened;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionSettled;
import me.sumihiran.auctionhouse.rules.DomainEvent.BidPlaced;
import me.sumihiran.auctionhouse.rules.DomainEvent.MoneyDeposited;
import me.sumihiran.auctionhouse.rules.DomainEvent.ParticipantRegistered;
import me.sumihiran.auctionhouse.rules.Participant;
import me.sumihiran.auctionhouse.rules.Wallet;
import org.axonframework.eventsourcing.annotation.EventCriteriaBuilder;
import org.axonframework.eventsourcing.annotation.EventSourcedEntity;
import org.axonframework.eventsourcing.annotation.EventSourcingHandler;
import org.axonframework.eventsourcing.annotation.reflection.EntityCreator;
import org.axonframework.eventsourcing.annotation.reflection.InjectEntityId;
import org.axonframework.messaging.eventstreaming.EventCriteria;

/**
 * The state that a bid is decided on: its auction, and its bidder's money.
 *
 * <p>Both are read at once, and the bid is stored only if neither has changed since. This keeps
 * the bidder from spending the same money on two auctions, without a lock or a saga.
 */
@EventSourcedEntity
public class BiddingState {

    final Auction auction;
    final Participant bidder;
    final Wallet wallet;

    /**
     * Create the state before any event has been read.
     *
     * @param target the auction and the bidder
     */
    @EntityCreator
    public BiddingState(@InjectEntityId PlaceBid.Target target) {
        auction = new Auction(target.auction());
        bidder = new Participant(target.bidder());
        wallet = new Wallet(target.bidder());
    }

    /**
     * Select the events of the auction, and those that concern the bidder's money.
     *
     * @param target the auction and the bidder
     * @return the criteria for both
     */
    @EventCriteriaBuilder
    public static EventCriteria criteria(PlaceBid.Target target) {
        return EventCriteria.either(
                Criteria.tagged("auction", target.auction(),
                        AuctionOpened.class, BidPlaced.class, AuctionSettled.class, AuctionClosedUnsold.class),
                Criteria.tagged("participant", target.bidder(),
                        ParticipantRegistered.class, MoneyDeposited.class, BidPlaced.class, AuctionSettled.class));
    }

    @EventSourcingHandler
    void on(AuctionOpened event) {
        auction.apply(event);
    }

    @EventSourcingHandler
    void on(BidPlaced event) {
        auction.apply(event);
        wallet.apply(event);
    }

    @EventSourcingHandler
    void on(AuctionSettled event) {
        auction.apply(event);
        wallet.apply(event);
    }

    @EventSourcingHandler
    void on(AuctionClosedUnsold event) {
        auction.apply(event);
    }

    @EventSourcingHandler
    void on(ParticipantRegistered event) {
        bidder.apply(event);
    }

    @EventSourcingHandler
    void on(MoneyDeposited event) {
        wallet.apply(event);
    }
}
