package me.sumihiran.auctionhouse.commands;

import me.sumihiran.auctionhouse.rules.DomainEvent.EmailChanged;
import me.sumihiran.auctionhouse.rules.DomainEvent.ParticipantRegistered;
import me.sumihiran.auctionhouse.rules.EmailAddress;
import org.axonframework.eventsourcing.annotation.EventCriteriaBuilder;
import org.axonframework.eventsourcing.annotation.EventSourcedEntity;
import org.axonframework.eventsourcing.annotation.EventSourcingHandler;
import org.axonframework.eventsourcing.annotation.reflection.EntityCreator;
import org.axonframework.eventsourcing.annotation.reflection.InjectEntityId;
import org.axonframework.messaging.eventstreaming.EventCriteria;

/**
 * The state that the registration of a participant is decided on: whether someone holds the email
 * address.
 */
@EventSourcedEntity
public class EmailState {

    final EmailAddress email;

    /**
     * Create the state before any event has been read.
     *
     * @param address the address asked for
     */
    @EntityCreator
    public EmailState(@InjectEntityId String address) {
        email = new EmailAddress(address);
    }

    /**
     * Select the events in which the address was taken or given up.
     *
     * @param address the address asked for
     * @return the criteria
     */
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
