package me.sumihiran.auctionhouse.measure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.InstantSource;
import java.util.UUID;
import me.sumihiran.auctionhouse.AuctionHouse;
import me.sumihiran.auctionhouse.TestServer;
import me.sumihiran.auctionhouse.rules.Command.RegisterParticipant;
import org.axonframework.eventsourcing.eventstore.EventStorageEngine;
import org.junit.jupiter.api.Test;

/**
 * Tests that the timings tell the server's share of a command from the framework's.
 */
class MeasurementTest {

    private static final int WARM_UP = 30;
    private static final int MEASURED = 150;

    @Test
    void times_reads_appends_and_attempts() {
        var timings = measure(Duration.ZERO);

        for (var name : new String[] {"read", "read, first event", "append", "attempt RegisterParticipant"}) {
            assertEquals(MEASURED, timings.times().get(name).count(), name);
        }
        // An address nobody holds: the read finds nothing. Each command appends two events.
        assertEquals(0, timings.counts().get("events read").max());
        assertEquals(2, timings.counts().get("events appended").max());
    }

    @Test
    void a_slower_server_shows_in_its_time_and_not_in_the_framework_share() {
        var plain = measure(Duration.ZERO);
        var slow = measure(Duration.ofMillis(5));

        double append = gain(plain, slow, "append");
        double read = gain(plain, slow, "read");
        double attempt = gain(plain, slow, "attempt RegisterParticipant");
        assertTrue(append >= 4.5, "the append took " + append + " ms longer");
        assertEquals(0, read, 1.0, "reads changed by " + read + " ms");
        assertEquals(append, attempt, 2.0, "the framework's share changed by " + (attempt - append) + " ms");
    }

    private static Snapshot measure(Duration appendDelay) {
        var timings = new Timings();
        var warm = timings.snapshot();
        try (var house = new AuctionHouse(TestServer.address(), InstantSource.system(), registry -> {
            timings.observe(registry);
            registry.registerDecorator(EventStorageEngine.class, -1,
                    (config, name, engine) -> new SlowStorageEngine(engine, appendDelay));
        })) {
            for (int i = 0; i < WARM_UP + MEASURED; i++) {
                if (i == WARM_UP) {
                    warm = timings.snapshot();
                }
                UUID someone = UUID.randomUUID();
                house.send(new RegisterParticipant(someone, someone + "@example.com", 100)).join();
            }
        }
        return timings.snapshot().minus(warm);
    }

    private static double gain(Snapshot before, Snapshot after, String name) {
        return after.times().get(name).p50() - before.times().get(name).p50();
    }
}
