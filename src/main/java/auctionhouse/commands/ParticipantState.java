package auctionhouse.commands;

import auctionhouse.rules.DomainEvent.ParticipantRegistered;
import auctionhouse.rules.Participant;
import java.util.UUID;
import org.axonframework.eventsourcing.annotation.EventCriteriaBuilder;
import org.axonframework.eventsourcing.annotation.EventSourcedEntity;
import org.axonframework.eventsourcing.annotation.EventSourcingHandler;
import org.axonframework.eventsourcing.annotation.reflection.EntityCreator;
import org.axonframework.eventsourcing.annotation.reflection.InjectEntityId;
import org.axonframework.messaging.eventstreaming.EventCriteria;

/** What registering an item or depositing money is decided on: whether the participant is known. */
@EventSourcedEntity
public class ParticipantState {

    final Participant participant;

    @EntityCreator
    public ParticipantState(@InjectEntityId UUID participant) {
        this.participant = new Participant(participant);
    }

    @EventCriteriaBuilder
    public static EventCriteria criteria(UUID participant) {
        return Criteria.tagged("participant", participant, ParticipantRegistered.class);
    }

    @EventSourcingHandler
    void on(ParticipantRegistered event) {
        participant.apply(event);
    }
}
