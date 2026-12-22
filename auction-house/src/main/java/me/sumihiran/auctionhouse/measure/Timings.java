package me.sumihiran.auctionhouse.measure;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import me.sumihiran.auctionhouse.AuctionHouse;
import org.HdrHistogram.ConcurrentHistogram;
import org.axonframework.common.configuration.ComponentRegistry;
import org.axonframework.eventsourcing.eventstore.EventStorageEngine;
import org.axonframework.messaging.commandhandling.CommandBus;

/**
 * Times and counts by name, kept since the start.
 *
 * <p>Two snapshots, one {@linkplain Snapshot#minus(Snapshot) minus} the other, tell what happened
 * between them. Times are kept to the microsecond, in HdrHistogram's buckets of three significant
 * digits. Safe for use by several threads.
 */
public final class Timings {

    private final Map<String, ConcurrentHistogram> times = new ConcurrentHashMap<>();
    private final Map<String, ConcurrentHistogram> counts = new ConcurrentHashMap<>();

    /**
     * Time an application's attempts at commands, and what its server does for it.
     *
     * @param registry the registry of the application to time
     */
    public void observe(ComponentRegistry registry) {
        registry.registerDecorator(EventStorageEngine.class, 0,
                        (config, name, engine) -> new TimedStorageEngine(engine, this))
                .registerDecorator(CommandBus.class, AuctionHouse.RETRY_ORDER - 1,
                        (config, name, bus) -> new TimedCommandBus(bus, this));
    }

    /**
     * Keep a time under the given name.
     *
     * @param name what was timed
     * @param nanos the time in nanoseconds
     */
    public void time(String name, long nanos) {
        keep(times, name, nanos / 1_000);
    }

    /**
     * Keep a number under the given name.
     *
     * @param name what was counted, such as the events of a read
     * @param value the number
     */
    public void count(String name, long value) {
        keep(counts, name, value);
    }

    private static void keep(Map<String, ConcurrentHistogram> histograms, String name, long value) {
        histograms.computeIfAbsent(name, _ -> new ConcurrentHistogram(3)).recordValue(Math.max(0, value));
    }

    /**
     * Return a copy of everything kept so far.
     */
    public Snapshot snapshot() {
        return Snapshot.of(times, counts);
    }
}
