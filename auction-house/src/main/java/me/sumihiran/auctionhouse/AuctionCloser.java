package me.sumihiran.auctionhouse;

import java.time.InstantSource;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import me.sumihiran.auctionhouse.projections.OpenAuctions.OpenAuction;
import me.sumihiran.auctionhouse.rules.Command.SettleAuction;
import me.sumihiran.auctionhouse.rules.Decision;

/**
 * Background job that settles auctions whose closing time has come.
 *
 * <p>Finds them through {@link AuctionHouse#openAuctions()}, so that nothing is lost in a restart.
 * It starts once the projection has read the earlier events, because auctions that were settled long
 * ago look open until then. If the projection is behind, an auction is settled late, but the rules
 * still refuse any bid that comes after its closing time.
 */
public final class AuctionCloser implements AutoCloseable {

    private static final long INTERVAL_MILLIS = 200;

    private final AuctionHouse house;
    private final InstantSource clock;
    private final Replay replay;

    /**
     * Auctions with a settlement on its way, or settled but not yet gone from the projection.
     */
    private final Map<UUID, CompletableFuture<Decision>> handled = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("auction-closer").factory());

    /**
     * Create a new {@code AuctionCloser} and start looking for auctions to settle.
     *
     * @param house the application to send settlements to
     * @param clock tells when an auction is over
     */
    public AuctionCloser(AuctionHouse house, InstantSource clock) {
        this.house = house;
        this.clock = clock;
        replay = new Replay(house.endAtStart());
        timer.scheduleWithFixedDelay(this::closeAuctions, 0, INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
    }

    private void closeAuctions() {
        if (!replay.isOver(house.positionOfOpenAuctions())) {
            return;
        }
        Set<UUID> over = house.openAuctions().overBy(clock.instant()).map(OpenAuction::auction).collect(Collectors.toSet());
        handled.keySet().retainAll(over);
        for (UUID auction : over) {
            var settlement = handled.get(auction);
            // One that didn't work out is sent again.
            if (settlement == null || settlement.isDone() && !isSettled(settlement)) {
                handled.put(auction, house.send(new SettleAuction(auction)));
            }
        }
    }

    private static boolean isSettled(CompletableFuture<Decision> settlement) {
        return !settlement.isCompletedExceptionally() && settlement.join() instanceof Decision.Accepted;
    }

    /**
     * Stop looking for auctions, and wait until the settlements on their way have ended.
     */
    @Override
    public void close() {
        timer.close();
        CompletableFuture.allOf(handled.values().toArray(CompletableFuture<?>[]::new)).exceptionally(failure -> null).join();
    }
}
