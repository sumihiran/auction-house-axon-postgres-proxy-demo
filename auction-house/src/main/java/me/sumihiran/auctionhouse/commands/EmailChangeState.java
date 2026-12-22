package me.sumihiran.auctionhouse.commands;

import me.sumihiran.auctionhouse.rules.Command.ChangeEmail;
import me.sumihiran.auctionhouse.rules.DomainEvent.EmailChanged;
import me.sumihiran.auctionhouse.rules.DomainEvent.ParticipantRegistered;
import me.sumihiran.auctionhouse.rules.EmailAddress;
import me.sumihiran.auctionhouse.rules.Participant;
import org.axonframework.eventsourcing.annotation.EventCriteriaBuilder;
import org.axonframework.eventsourcing.annotation.EventSourcedEntity;
import org.axonframework.eventsourcing.annotation.EventSourcingHandler;
import org.axonframework.eventsourcing.annotation.reflection.EntityCreator;
import org.axonframework.eventsourcing.annotation.reflection.InjectEntityId;
import org.axonframework.messaging.eventstreaming.EventCriteria;

/**
 * The state that a change of email address is decided on: whether someone holds the new address,
 * and whether the participant is known.
 */
@EventSourcedEntity
public class EmailChangeState {

    final Participant participant;
    final EmailAddress newEmail;

    /**
     * Create the state before any event has been read.
     *
     * @param target the participant and the new address
     */
    @EntityCreator
    public EmailChangeState(@InjectEntityId ChangeEmail.Target target) {
        participant = new Participant(target.participant());
        newEmail = new EmailAddress(target.newEmail());
    }

    /**
     * Select the events that concern the new address, and those that concern the participant's
     * own.
     *
     * @param target the participant and the new address
     * @return the criteria for both
     */
    @EventCriteriaBuilder
    public static EventCriteria criteria(ChangeEmail.Target target) {
        return EventCriteria.either(
                Criteria.tagged("email", target.newEmail(), ParticipantRegistered.class, EmailChanged.class),
                Criteria.tagged("participant", target.participant(), ParticipantRegistered.class, EmailChanged.class));
    }

    @EventSourcingHandler
    void on(ParticipantRegistered event) {
        participant.apply(event);
        newEmail.apply(event);
    }

    @EventSourcingHandler
    void on(EmailChanged event) {
        participant.apply(event);
        newEmail.apply(event);
    }
}
