package me.sumihiran.auctionhouse.projections;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionSettled;
import me.sumihiran.auctionhouse.rules.DomainEvent.BidPlaced;
import me.sumihiran.auctionhouse.rules.DomainEvent.MoneyDeposited;
import org.axonframework.messaging.eventhandling.annotation.EventHandler;

/**
 * Projection of every participant's money.
 *
 * <p>Kept in memory, and a little behind the events.
 */
public class Balances {

    /**
     * The money of a participant, in cents.
     *
     * @param available the money the participant can bid with
     * @param reserved the money that their leading bids hold
     */
    public record Balance(long available, long reserved) {
        private Balance plus(long available, long reserved) {
            return new Balance(this.available + available, this.reserved + reserved);
        }
    }

    private static final Balance NOTHING = new Balance(0, 0);

    private final Map<UUID, Balance> balances = new ConcurrentHashMap<>();

    /**
     * The amount of the leading bid by auction. Used by the event handlers only, which the
     * framework runs one at a time.
     */
    private final Map<UUID, Long> leadingBids = new HashMap<>();

    /**
     * Find the balance of a participant.
     *
     * @param participant the participant to look for
     * @return the balance, or an empty {@code Optional} if the participant never had any money
     */
    public Optional<Balance> find(UUID participant) {
        return Optional.ofNullable(balances.get(participant));
    }

    /**
     * Return a copy of all balances at this moment, by participant.
     */
    public Map<UUID, Balance> all() {
        return Map.copyOf(balances);
    }

    @EventHandler
    void on(MoneyDeposited event) {
        add(event.participant(), event.amount(), 0);
    }

    @EventHandler
    void on(BidPlaced event) {
        Long overtaken = leadingBids.put(event.auction(), event.amount());
        if (event.previousBidder() != null) {
            add(event.previousBidder(), overtaken, -overtaken);
        }
        add(event.bidder(), -event.amount(), event.amount());
    }

    @EventHandler
    void on(AuctionSettled event) {
        leadingBids.remove(event.auction());
        add(event.winner(), 0, -event.price());
        add(event.seller(), event.price(), 0);
    }

    private void add(UUID participant, long available, long reserved) {
        balances.put(participant, balances.getOrDefault(participant, NOTHING).plus(available, reserved));
    }
}
