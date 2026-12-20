package auctionhouse;

import auctionhouse.projections.OpenAuctions.OpenAuction;
import auctionhouse.rules.Command.SettleAuction;
import auctionhouse.rules.Decision;
import java.time.InstantSource;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Settles auctions whose closing time has come.
 *
 * <p>It finds them in the projection of open auctions, so nothing is lost in a restart. If the
 * projection is behind, an auction is settled late, but no bid gets in: the rules refuse it.
 */
public final class AuctionCloser implements AutoCloseable {

    private static final long INTERVAL_MILLIS = 200;

    private final AuctionHouse house;
    private final InstantSource clock;
    /** Auctions with a command on its way, or settled but not yet gone from the projection. */
    private final Set<UUID> handled = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("auction-closer").factory());

    public AuctionCloser(AuctionHouse house, InstantSource clock) {
        this.house = house;
        this.clock = clock;
        timer.scheduleWithFixedDelay(this::closeAuctions, 0, INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
    }

    private void closeAuctions() {
        Set<UUID> over = house.openAuctions().overBy(clock.instant()).map(OpenAuction::auction).collect(Collectors.toSet());
        handled.retainAll(over);
        for (UUID auction : over) {
            if (handled.add(auction)) {
                house.send(new SettleAuction(auction)).whenComplete((decision, failure) -> {
                    if (!(decision instanceof Decision.Accepted)) {
                        // Found again the next time round.
                        handled.remove(auction);
                    }
                });
            }
        }
    }

    @Override
    public void close() {
        timer.close();
    }
}
