package me.sumihiran.auctionhouse.commands;

import org.axonframework.messaging.core.MessageTypeResolver;
import org.axonframework.messaging.core.annotation.AnnotationMessageTypeResolver;
import org.axonframework.messaging.eventstreaming.EventCriteria;
import org.axonframework.messaging.eventstreaming.Tag;

/**
 * Factory for the criteria that select the events of a decision.
 */
final class Criteria {

    private static final MessageTypeResolver NAMES = new AnnotationMessageTypeResolver();

    private Criteria() {}

    /**
     * Select the events of the given types that carry a tag.
     *
     * @param key the key of the tag
     * @param value the value of the tag, in its string form
     * @param types the event types to select
     * @return the criteria
     */
    static EventCriteria tagged(String key, Object value, Class<?>... types) {
        return EventCriteria.havingTags(Tag.of(key, value.toString())).andBeingOneOfTypes(NAMES, types);
    }
}
