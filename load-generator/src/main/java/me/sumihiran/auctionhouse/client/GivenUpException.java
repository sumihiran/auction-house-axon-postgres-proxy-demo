package me.sumihiran.auctionhouse.client;

/**
 * Thrown when conflicts wore a command out. None of its events are stored.
 */
public final class GivenUpException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Create a new {@code GivenUpException}.
     *
     * @param message what the auction house answered
     */
    public GivenUpException(String message) {
        super(message);
    }
}
