package auctionhouse.rules;

import auctionhouse.rules.DomainEvent.EmailChanged;
import auctionhouse.rules.DomainEvent.ParticipantRegistered;
import java.util.UUID;

/** Whether a participant is registered, and with which email address. */
public final class Participant implements Model {

    private final UUID id;
    private String email;

    public Participant(UUID id) {
        this.id = id;
    }

    boolean isRegistered() {
        return email != null;
    }

    String email() {
        return email;
    }

    @Override
    public void apply(DomainEvent event) {
        switch (event) {
            case ParticipantRegistered registered when registered.participant().equals(id) -> email = registered.email();
            case EmailChanged changed when changed.participant().equals(id) -> email = changed.newEmail();
            default -> {}
        }
    }
}
