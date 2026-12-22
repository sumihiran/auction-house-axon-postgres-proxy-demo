package me.sumihiran.auctionhouse.store;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.server.ServerConnection;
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
 * Direct access to all events of the auction house on a server, without any rules.
 *
 * <p>Has a connection of its own, so that it shows what is stored and not what an application
 * makes of it.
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
     * Create a new {@code EventLog} and connect to the server.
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
     * Read every event, oldest first.
     *
     * @param reader takes each event in turn
     * @return the number of events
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

    /**
     * Store the given events together, whatever was stored before.
     *
     * <p>Returns once the server has confirmed them.
     *
     * @param events the events to store
     */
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
