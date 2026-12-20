package auctionhouse.commands;

import auctionhouse.rules.DomainEvent.EmailChanged;
import auctionhouse.rules.DomainEvent.ParticipantRegistered;
import auctionhouse.rules.EmailAddress;
import org.axonframework.eventsourcing.annotation.EventCriteriaBuilder;
import org.axonframework.eventsourcing.annotation.EventSourcedEntity;
import org.axonframework.eventsourcing.annotation.EventSourcingHandler;
import org.axonframework.eventsourcing.annotation.reflection.EntityCreator;
import org.axonframework.eventsourcing.annotation.reflection.InjectEntityId;
import org.axonframework.messaging.eventstreaming.EventCriteria;

/** What registering a participant is decided on: whether someone holds the email address. */
@EventSourcedEntity
public class EmailState {

    final EmailAddress email;

    @EntityCreator
    public EmailState(@InjectEntityId String address) {
        email = new EmailAddress(address);
    }

    @EventCriteriaBuilder
    public static EventCriteria criteria(String address) {
        return Criteria.tagged("email", address, ParticipantRegistered.class, EmailChanged.class);
    }

    @EventSourcingHandler
    void on(ParticipantRegistered event) {
        email.apply(event);
    }

    @EventSourcingHandler
    void on(EmailChanged event) {
        email.apply(event);
    }
}
