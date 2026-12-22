package me.sumihiran.auctionhouse.rules;

import java.util.UUID;
import me.sumihiran.auctionhouse.rules.DomainEvent.EmailChanged;
import me.sumihiran.auctionhouse.rules.DomainEvent.ParticipantRegistered;

/**
 * {@link Model} of a single participant: whether they are registered, and with which email
 * address.
 */
public final class Participant implements Model {

    private final UUID id;
    private String email;

    /**
     * Create a new {@code Participant} that has not been registered yet.
     *
     * @param id the participant whose events are taken into account
     */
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
