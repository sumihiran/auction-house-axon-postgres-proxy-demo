package me.sumihiran.auctionhouse;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link Replay}.
 */
class ReplayTest {

    private final Replay replay = new Replay(100);

    @Test
    void lasts_while_the_projection_moves_on() {
        assertFalse(replay.isOver(OptionalLong.empty()));
        assertFalse(replay.isOver(OptionalLong.empty()), "it hasn't begun");
        assertFalse(replay.isOver(OptionalLong.of(10)));
        assertFalse(replay.isOver(OptionalLong.of(99)));
    }

    @Test
    void lasts_through_pauses() {
        for (long position = 10; position < 100; position += 10) {
            for (int i = 0; i < Replay.CHECKS; i++) {
                assertFalse(replay.isOver(OptionalLong.of(position)));
            }
        }
    }

    @Test
    void ends_at_the_end_of_the_store() {
        assertFalse(replay.isOver(OptionalLong.of(99)));
        assertTrue(replay.isOver(OptionalLong.of(100)));
    }

    @Test
    void ends_where_the_projection_stands_still_and_stays_over() {
        assertFalse(replay.isOver(OptionalLong.of(60)));
        for (int i = 1; i < Replay.CHECKS; i++) {
            assertFalse(replay.isOver(OptionalLong.of(60)), "it may only have paused");
        }
        assertTrue(replay.isOver(OptionalLong.of(60)));
        assertTrue(replay.isOver(OptionalLong.of(70)), "new events don't bring it back");
    }
}
