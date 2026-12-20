package auctionhouse.server;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import auctionhouse.rules.DomainEvent;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.axonframework.common.configuration.AxonConfiguration;
import org.axonframework.eventsourcing.configuration.EventSourcingConfigurer;
import org.axonframework.eventsourcing.eventstore.AnnotationBasedTagResolver;
import org.axonframework.eventsourcing.eventstore.AppendCondition;
import org.axonframework.eventsourcing.eventstore.EventStorageEngine;
import org.axonframework.eventsourcing.eventstore.GenericTaggedEventMessage;
import org.axonframework.eventsourcing.eventstore.SourcingCondition;
import org.axonframework.eventsourcing.eventstore.TagResolver;
import org.axonframework.eventsourcing.eventstore.TaggedEventMessage;
import org.axonframework.messaging.core.MessageTypeResolver;
import org.axonframework.messaging.core.QualifiedName;
import org.axonframework.messaging.core.annotation.AnnotationMessageTypeResolver;
import org.axonframework.messaging.eventhandling.GenericEventMessage;
import org.axonframework.messaging.eventhandling.conversion.EventConverter;
import org.axonframework.messaging.eventstreaming.EventCriteria;

/**
 * All events of the auction house on a server, without any rules. It has a connection of its own,
 * so it shows what is stored and not what an application makes of it.
 */
public final class EventLog implements AutoCloseable {

    private static final MessageTypeResolver NAMES = new AnnotationMessageTypeResolver();
    private static final TagResolver TAGS = new AnnotationBasedTagResolver();
    private static final Map<QualifiedName, Class<? extends DomainEvent>> TYPES =
            Arrays.stream(DomainEvent.class.getPermittedSubclasses())
                    .map(type -> type.asSubclass(DomainEvent.class))
                    .collect(toMap(type -> NAMES.resolveOrThrow(type).qualifiedName(), identity()));

    private final AxonConfiguration configuration;
    private final EventStorageEngine engine;
    private final EventConverter converter;

    /**
     * Connects to a server.
     *
     * @param address the server's host name and gRPC port
     */
    public EventLog(String address) {
        configuration = EventSourcingConfigurer.create()
                .componentRegistry(registry -> ServerConnection.register(registry, address))
                .build();
        configuration.start();
        engine = configuration.getComponent(EventStorageEngine.class);
        converter = configuration.getComponent(EventConverter.class);
    }

    /**
     * Reads every event, oldest first.
     *
     * @return how many there are
     */
    public long read(Consumer<DomainEvent> reader) {
        return engine.source(SourcingCondition.conditionFor(EventCriteria.havingAnyTag().andBeingOneOfTypes(TYPES.keySet())))
                .reduce(0L, (count, entry) -> {
                    var type = TYPES.get(entry.message().type().qualifiedName());
                    if (type == null) {
                        // The end of the events, which the framework marks with a message of its own.
                        return count;
                    }
                    reader.accept(entry.message().payloadAs(type, converter));
                    return count + 1;
                })
                .join();
    }

    /** Stores events together, whatever was stored before. */
    public void append(List<DomainEvent> events) {
        List<TaggedEventMessage<?>> messages = events.stream().<TaggedEventMessage<?>>map(event -> {
            var message = new GenericEventMessage(NAMES.resolveOrThrow(event), event);
            return new GenericTaggedEventMessage<>(message, TAGS.resolve(message));
        }).toList();
        engine.appendEvents(AppendCondition.none(), null, messages).join().commit().join();
    }

    @Override
    public void close() {
        configuration.shutdown();
    }
}
