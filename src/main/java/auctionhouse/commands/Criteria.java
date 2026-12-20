package auctionhouse.commands;

import org.axonframework.messaging.core.MessageTypeResolver;
import org.axonframework.messaging.core.annotation.AnnotationMessageTypeResolver;
import org.axonframework.messaging.eventstreaming.EventCriteria;
import org.axonframework.messaging.eventstreaming.Tag;

final class Criteria {

    private static final MessageTypeResolver NAMES = new AnnotationMessageTypeResolver();

    private Criteria() {}

    /** Selects the events of some types that carry a tag. */
    static EventCriteria tagged(String key, Object value, Class<?>... types) {
        return EventCriteria.havingTags(Tag.of(key, value.toString())).andBeingOneOfTypes(NAMES, types);
    }
}
