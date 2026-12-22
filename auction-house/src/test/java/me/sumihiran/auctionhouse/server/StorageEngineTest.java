package me.sumihiran.auctionhouse.server;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import me.sumihiran.auctionhouse.TestServer;
import org.axonframework.common.configuration.AxonConfiguration;
import org.axonframework.eventsourcing.configuration.EventSourcingConfigurer;
import org.axonframework.eventsourcing.eventstore.AppendCondition;
import org.axonframework.eventsourcing.eventstore.AppendEventsTransactionRejectedException;
import org.axonframework.eventsourcing.eventstore.EventStorageEngine;
import org.axonframework.eventsourcing.eventstore.EventStorageEngine.AppendTransaction;
import org.axonframework.eventsourcing.eventstore.GenericTaggedEventMessage;
import org.axonframework.messaging.core.MessageType;
import org.axonframework.messaging.eventhandling.GenericEventMessage;
import org.axonframework.messaging.eventstreaming.EventCriteria;
import org.axonframework.messaging.eventstreaming.Tag;
import org.junit.jupiter.api.Test;

/**
 * Tests that {@link ConflictAwareStorageEngine} reports a conflict as a conflict, and a lost
 * connection as something else.
 */
class StorageEngineTest {

    private final Tag tag = Tag.of("test", UUID.randomUUID().toString());

    @Test
    void reports_a_conflict_as_a_conflict() throws Exception {
        try (var relay = new Relay(TestServer.address()); var server = new Connected(relay.address())) {
            assertDoesNotThrow(() -> commit(append(server)));

            assertInstanceOf(AppendEventsTransactionRejectedException.class, failureOf(append(server)));
        }
    }

    @Test
    void does_not_report_a_lost_connection_as_a_conflict() throws Exception {
        try (var relay = new Relay(TestServer.address()); var server = new Connected(relay.address())) {
            var transaction = append(server);

            relay.cut();

            var failure = failureOf(transaction);
            assertFalse(failure instanceof AppendEventsTransactionRejectedException, () -> "reported as " + failure);
        }
    }

    /**
     * Prepare an event that may be stored only if no other has its tag.
     */
    private AppendTransaction<?> append(Connected server) {
        var event = new GenericEventMessage(new MessageType("test.Happened"), "something");
        return server.engine()
                .appendEvents(
                        AppendCondition.withCriteria(EventCriteria.havingTags(tag)),
                        null,
                        List.of(new GenericTaggedEventMessage<>(event, Set.of(tag))))
                .join();
    }

    private static void commit(AppendTransaction<?> transaction) {
        transaction.commit().orTimeout(15, TimeUnit.SECONDS).join();
    }

    private static Throwable failureOf(AppendTransaction<?> transaction) {
        return assertThrows(CompletionException.class, () -> commit(transaction)).getCause();
    }

    private record Connected(AxonConfiguration configuration) implements AutoCloseable {
        Connected(String address) {
            this(EventSourcingConfigurer.create()
                    .componentRegistry(registry -> ServerConnection.register(registry, address))
                    .build());
            configuration.start();
        }

        EventStorageEngine engine() {
            return configuration.getComponent(EventStorageEngine.class);
        }

        @Override
        public void close() {
            configuration.shutdown();
        }
    }
}
