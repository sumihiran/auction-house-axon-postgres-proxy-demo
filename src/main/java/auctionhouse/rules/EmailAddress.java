package auctionhouse.rules;

import auctionhouse.rules.DomainEvent.EmailChanged;
import auctionhouse.rules.DomainEvent.ParticipantRegistered;

/** Whether someone holds an email address. */
public final class EmailAddress implements Model {

    private final String address;
    private boolean taken;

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
