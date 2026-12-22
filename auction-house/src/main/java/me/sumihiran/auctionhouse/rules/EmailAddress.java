package me.sumihiran.auctionhouse.rules;

import me.sumihiran.auctionhouse.rules.DomainEvent.EmailChanged;
import me.sumihiran.auctionhouse.rules.DomainEvent.ParticipantRegistered;

/**
 * {@link Model} of a single email address, which tells whether a participant holds it.
 */
public final class EmailAddress implements Model {

    private final String address;
    private boolean taken;

    /**
     * Create a new {@code EmailAddress} that nobody holds.
     *
     * @param address the address whose events are taken into account
     */
    public EmailAddress(String address) {
        this.address = address;
    }

    boolean isTaken() {
        return taken;
    }

    @Override
    public void apply(DomainEvent event) {
        switch (event) {
            case ParticipantRegistered registered when registered.email().equals(address) -> taken = true;
            case EmailChanged changed when changed.newEmail().equals(address) -> taken = true;
            case EmailChanged changed when changed.oldEmail().equals(address) -> taken = false;
            default -> {}
        }
    }
}
