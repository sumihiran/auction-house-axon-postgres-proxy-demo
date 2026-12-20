package auctionhouse.projections;

import auctionhouse.rules.DomainEvent.AuctionSettled;
import auctionhouse.rules.DomainEvent.BidPlaced;
import auctionhouse.rules.DomainEvent.MoneyDeposited;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.axonframework.messaging.eventhandling.annotation.EventHandler;

/** Everyone's money. Kept in memory, and a little behind the events. */
public class Balances {

    /**
     * A participant's money, in cents.
     *
     * @param available what they can bid with
     * @param reserved  what their leading bids hold
     */
    public record Balance(long available, long reserved) {
        private Balance plus(long available, long reserved) {
            return new Balance(this.available + available, this.reserved + reserved);
        }
    }

    private static final Balance NOTHING = new Balance(0, 0);

    private final Map<UUID, Balance> balances = new ConcurrentHashMap<>();
    /** Only the event handlers use this, and the framework runs them one at a time. */
    private final Map<UUID, Long> leadingBids = new HashMap<>();

    public Optional<Balance> find(UUID participant) {
        return Optional.ofNullable(balances.get(participant));
    }

    /** Everyone's balance at this moment. */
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
