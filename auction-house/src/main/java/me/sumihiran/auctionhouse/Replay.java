package me.sumihiran.auctionhouse;

import java.util.OptionalLong;

/**
 * Tells when a projection has read the events that were stored before it started.
 *
 * <p>A projection receives only the events it handles, so it may never get to the end of the store.
 * It then stands still, which is taken as the end if it lasts for several checks.
 */
final class Replay {

    /**
     * How many checks in a row have to find the projection where it was. The first events of a big
     * store can take a moment.
     */
    static final int CHECKS = 5;

    private final long end;
    private OptionalLong lastPosition = OptionalLong.empty();
    private int checksInPlace;
    private boolean over;

    /**
     * Create a new {@code Replay}.
     *
     * @param end the position of the last event that was stored at the start
     */
    Replay(long end) {
        this.end = end;
    }

    /**
     * Return whether the replay is over. Once it is, it stays so.
     *
     * @param position the position of the projection now, or empty if it has no events yet
     */
    boolean isOver(OptionalLong position) {
        checksInPlace = position.isPresent() && position.equals(lastPosition) ? checksInPlace + 1 : 0;
        lastPosition = position;
        over = over || position.isPresent() && position.getAsLong() >= end || checksInPlace == CHECKS;
        return over;
    }
}
