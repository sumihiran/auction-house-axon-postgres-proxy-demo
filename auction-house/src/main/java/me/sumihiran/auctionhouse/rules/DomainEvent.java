package me.sumihiran.auctionhouse.rules;

import java.time.Instant;
import java.util.UUID;
import org.axonframework.eventsourcing.annotation.EventTag;
import org.axonframework.messaging.eventhandling.annotation.Event;

/**
 * Something that happened in the auction house. All amounts are whole cents.
 *
 * <p>Decisions find the events they depend on by the tags declared here.
 */
public sealed interface DomainEvent {

    /**
     * The prefix in the name of every stored event, as in {@code auctionhouse.BidPlaced}.
     */
    String NAMESPACE = "auctionhouse";

    /**
     * A participant was registered under an email address.
     *
     * @param participant the new participant
     * @param email the address the participant now holds
     */
    @Event(namespace = NAMESPACE)
    record ParticipantRegistered(
            @EventTag(key = "participant") UUID participant,
            @EventTag(key = "email") String email) implements DomainEvent {}

    /**
     * A participant exchanged one email address for another.
     *
     * @param participant the participant whose address changed
     * @param oldEmail the address that is free again
     * @param newEmail the address the participant now holds
     */
    @Event(namespace = NAMESPACE)
    record EmailChanged(
            @EventTag(key = "participant") UUID participant,
            @EventTag(key = "email") String oldEmail,
            @EventTag(key = "email") String newEmail) implements DomainEvent {}

    /**
     * Money was added to the balance of a participant.
     *
     * @param participant the participant who was credited
     * @param amount the amount added
     */
    @Event(namespace = NAMESPACE)
    record MoneyDeposited(
            @EventTag(key = "participant") UUID participant,
            long amount) implements DomainEvent {}

    /**
     * An item was registered to its first owner.
     *
     * @param item the new item
     * @param owner the participant who owns the item
     * @param name what the item is called
     */
    @Event(namespace = NAMESPACE)
    record ItemRegistered(
            @EventTag(key = "item") UUID item,
            UUID owner,
            String name) implements DomainEvent {}

    /**
     * An item was put up for auction.
     *
     * @param auction the new auction
     * @param item the item for sale
     * @param seller the participant who sells the item
     * @param minimumPrice the lowest amount a first bid may have
     * @param closesAt the time from which bids are refused
     */
    @Event(namespace = NAMESPACE)
    record AuctionOpened(
            @EventTag(key = "auction") UUID auction,
            @EventTag(key = "item") UUID item,
            UUID seller,
            long minimumPrice,
            Instant closesAt) implements DomainEvent {}

    /**
     * A bid took the lead in its auction.
     *
     * <p>Reserves the bidder's money, and frees the money of the bidder it overtakes.
     *
     * @param auction the auction that was bid on
     * @param bidder the participant who leads now
     * @param amount the amount to beat from now on
     * @param previousBidder the participant who led until now, or {@code null} for the first bid
     */
    @Event(namespace = NAMESPACE)
    record BidPlaced(
            @EventTag(key = "auction") UUID auction,
            @EventTag(key = "participant") UUID bidder,
            long amount,
            @EventTag(key = "participant") UUID previousBidder) implements DomainEvent {}

    /**
     * An auction was closed with a sale, in which the money and the item change hands together.
     *
     * @param auction the auction that was closed
     * @param item the item that was sold
     * @param seller the participant who receives the money
     * @param winner the participant who pays the price and now owns the item
     * @param price the amount of the highest bid
     */
    @Event(namespace = NAMESPACE)
    record AuctionSettled(
            @EventTag(key = "auction") UUID auction,
            @EventTag(key = "item") UUID item,
            @EventTag(key = "participant") UUID seller,
            @EventTag(key = "participant") UUID winner,
            long price) implements DomainEvent {}

    /**
     * An auction was closed without a single bid, and the seller keeps the item.
     *
     * @param auction the auction that was closed
     * @param item the item that was not sold
     */
    @Event(namespace = NAMESPACE)
    record AuctionClosedUnsold(
            @EventTag(key = "auction") UUID auction,
            @EventTag(key = "item") UUID item) implements DomainEvent {}
}
