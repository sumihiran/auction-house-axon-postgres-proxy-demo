package me.sumihiran.auctionhouse.commands;

import java.util.UUID;
import me.sumihiran.auctionhouse.rules.DomainEvent.ParticipantRegistered;
import me.sumihiran.auctionhouse.rules.Participant;
import org.axonframework.eventsourcing.annotation.EventCriteriaBuilder;
import org.axonframework.eventsourcing.annotation.EventSourcedEntity;
import org.axonframework.eventsourcing.annotation.EventSourcingHandler;
import org.axonframework.eventsourcing.annotation.reflection.EntityCreator;
import org.axonframework.eventsourcing.annotation.reflection.InjectEntityId;
import org.axonframework.messaging.eventstreaming.EventCriteria;

/**
 * The state that a deposit or the registration of an item is decided on: whether the participant
 * is known.
 */
@EventSourcedEntity
public class ParticipantState {

    final Participant participant;

    /**
     * Create the state before any event has been read.
     *
     * @param participant the participant to look for
     */
    @EntityCreator
    public ParticipantState(@InjectEntityId UUID participant) {
        this.participant = new Participant(participant);
    }

    /**
     * Select the registration of the participant.
     *
     * @param participant the participant to look for
     * @return the criteria
     */
    @EventCriteriaBuilder
    public static EventCriteria criteria(UUID participant) {
        return Criteria.tagged("participant", participant, ParticipantRegistered.class);
    }

    @EventSourcingHandler
    void on(ParticipantRegistered event) {
        participant.apply(event);
    }
}
