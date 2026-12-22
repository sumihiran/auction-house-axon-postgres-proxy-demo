package me.sumihiran.auctionhouse.traffic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.List;
import me.sumihiran.auctionhouse.traffic.Load.Stage;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link Load}.
 */
class LoadTest {

    @Test
    void reads_the_stages_and_warms_up_at_the_rate_of_the_first() {
        var load = Load.parse("100:60, 1000:30", Duration.ofSeconds(20));

        assertEquals(List.of(
                new Stage(100, Duration.ofSeconds(20), false),
                new Stage(100, Duration.ofSeconds(60), true),
                new Stage(1_000, Duration.ofSeconds(30), true)), load.stages());
        assertEquals(Duration.ofSeconds(80), load.startOf(2));
        assertEquals(Duration.ofSeconds(110), load.length());
    }

    @Test
    void needs_no_warm_up() {
        assertEquals(List.of(new Stage(500, Duration.ofSeconds(60), true)), Load.parse("500:60", Duration.ZERO).stages());
    }

    @Test
    void refuses_what_it_cannot_read() {
        for (String text : List.of("", "500", "500:60:1", "fast:60", "500:0", "500:-1")) {
            assertThrows(IllegalArgumentException.class, () -> Load.parse(text, Duration.ZERO), text);
        }
    }
}
