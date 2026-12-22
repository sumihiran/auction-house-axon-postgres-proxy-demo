package me.sumihiran.auctionhouse.measure;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link Snapshot}.
 */
class SnapshotTest {

    private final Timings timings = new Timings();

    @Test
    void tells_what_happened_between_two_snapshots() {
        timings.time("read", 90_000_000);
        timings.time("append", 1_000_000);
        timings.count("events read", 7);
        var before = timings.snapshot();
        timings.time("read", 2_000_000);
        timings.time("read", 4_000_000);
        timings.count("events read", 3);

        var between = timings.snapshot().minus(before);

        assertEquals(Set.of("read"), between.times().keySet(), "no append in between");
        assertEquals(2, between.times().get("read").count());
        assertEquals(4, between.times().get("read").max(), 0.01, "the slow read came before");
        assertEquals(3, between.counts().get("events read").max());
    }

    @Test
    void has_names_that_an_earlier_one_lacks() {
        var before = timings.snapshot();
        timings.time("read", 2_000_000);

        assertEquals(1, timings.snapshot().minus(before).times().get("read").count());
    }

    @Test
    void stays_the_same_when_sent() {
        timings.time("read", 2_345_000);
        timings.count("events read", 1_234);
        var snapshot = timings.snapshot();

        var received = snapshot.encoded().decoded();

        assertEquals(snapshot.times(), received.times());
        assertEquals(snapshot.counts(), received.counts());
    }
}
