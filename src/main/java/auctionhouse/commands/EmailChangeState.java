package auctionhouse.commands;

import auctionhouse.rules.Command.ChangeEmail;
import auctionhouse.rules.DomainEvent.EmailChanged;
import auctionhouse.rules.DomainEvent.ParticipantRegistered;
import auctionhouse.rules.EmailAddress;
import auctionhouse.rules.Participant;
import org.axonframework.eventsourcing.annotation.EventCriteriaBuilder;
import org.axonframework.eventsourcing.annotation.EventSourcedEntity;
import org.axonframework.eventsourcing.annotation.EventSourcingHandler;
import org.axonframework.eventsourcing.annotation.reflection.EntityCreator;
import org.axonframework.eventsourcing.annotation.reflection.InjectEntityId;
import org.axonframework.messaging.eventstreaming.EventCriteria;

/** What a change of email address is decided on: whether someone holds the new one, and the participant. */
@EventSourcedEntity
public class EmailChangeState {

    final Participant participant;
    final EmailAddress newEmail;

    @EntityCreator
    public EmailChangeState(@InjectEntityId ChangeEmail.Target target) {
        participant = new Participant(target.participant());
        newEmail = new EmailAddress(target.newEmail());
    }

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
