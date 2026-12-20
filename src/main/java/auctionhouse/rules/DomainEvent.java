package auctionhouse.rules;

import java.time.Instant;
import java.util.UUID;
import org.axonframework.eventsourcing.annotation.EventTag;
import org.axonframework.messaging.eventhandling.annotation.Event;

/**
 * Something that happened in the auction house. Amounts are whole cents.
 *
 * <p>The tags are what decisions find events by.
 */
public sealed interface DomainEvent {

    /** Comes before the name of every stored event, as in {@code auctionhouse.BidPlaced}. */
    String NAMESPACE = "auctionhouse";

    @Event(namespace = NAMESPACE)
    record ParticipantRegistered(
            @EventTag(key = "participant") UUID participant,
            @EventTag(key = "email") String email) implements DomainEvent {}

    @Event(namespace = NAMESPACE)
    record EmailChanged(
            @EventTag(key = "participant") UUID participant,
            @EventTag(key = "email") String oldEmail,
            @EventTag(key = "email") String newEmail) implements DomainEvent {}

    @Event(namespace = NAMESPACE)
    record MoneyDeposited(
            @EventTag(key = "participant") UUID participant,
            long amount) implements DomainEvent {}

    @Event(namespace = NAMESPACE)
    record ItemRegistered(
            @EventTag(key = "item") UUID item,
            UUID owner,
            String name) implements DomainEvent {}

    @Event(namespace = NAMESPACE)
    record AuctionOpened(
            @EventTag(key = "auction") UUID auction,
            @EventTag(key = "item") UUID item,
            UUID seller,
            long minimumPrice,
            Instant closesAt) implements DomainEvent {}

    /**
     * A bid that now leads its auction. It reserves the bidder's money, and frees the money of the
     * bidder it overtakes.
     *
     * @param previousBidder who led until now, or {@code null} for the first bid
     */
    @Event(namespace = NAMESPACE)
    record BidPlaced(
            @EventTag(key = "auction") UUID auction,
            @EventTag(key = "participant") UUID bidder,
            long amount,
            @EventTag(key = "participant") UUID previousBidder) implements DomainEvent {}

    /** A sale: the money and the item change hands together. */
    @Event(namespace = NAMESPACE)
    record AuctionSettled(
            @EventTag(key = "auction") UUID auction,
            @EventTag(key = "item") UUID item,
            @EventTag(key = "participant") UUID seller,
            @EventTag(key = "participant") UUID winner,
            long price) implements DomainEvent {}

    @Event(namespace = NAMESPACE)
    record AuctionClosedUnsold(
            @EventTag(key = "auction") UUID auction,
            @EventTag(key = "item") UUID item) implements DomainEvent {}
}
