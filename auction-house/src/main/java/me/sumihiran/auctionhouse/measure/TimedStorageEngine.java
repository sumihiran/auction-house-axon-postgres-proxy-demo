package me.sumihiran.auctionhouse.measure;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;
import org.axonframework.common.infra.ComponentDescriptor;
import org.axonframework.eventsourcing.eventstore.AppendCondition;
import org.axonframework.eventsourcing.eventstore.AppendEventsTransactionRejectedException;
import org.axonframework.eventsourcing.eventstore.ConsistencyMarker;
import org.axonframework.eventsourcing.eventstore.EventStorageEngine;
import org.axonframework.eventsourcing.eventstore.SourcingCondition;
import org.axonframework.eventsourcing.eventstore.TaggedEventMessage;
import org.axonframework.messaging.core.MessageStream;
import org.axonframework.messaging.core.unitofwork.ProcessingContext;
import org.axonframework.messaging.eventhandling.EventMessage;
import org.axonframework.messaging.eventhandling.TerminalEventMessage;
import org.axonframework.messaging.eventhandling.processing.streaming.token.TrackingToken;
import org.axonframework.messaging.eventstreaming.StreamingCondition;

/**
 * {@link EventStorageEngine} that times what the server does for the application, in the same way
 * for every server.
 *
 * <p>The following timings are kept:
 * <ul>
 * <li>{@code read}: from a command's read request to its last event. Includes applying the events
 * to the model while the rest arrive.</li>
 * <li>{@code read, first event}: from a command's read request to its first event, with hardly any
 * of the application's own work.</li>
 * <li>{@code append}: from commit to confirmation.</li>
 * <li>{@code append, conflict}: from commit to refusal, because events it depends on were stored
 * in the meantime.</li>
 * <li>{@code delivery}: from the creation of an event in a command to its arrival at the stream of
 * a projection. Includes the rest of the command and the append.</li>
 * </ul>
 */
final class TimedStorageEngine implements EventStorageEngine {

    private final EventStorageEngine engine;
    private final Timings timings;

    TimedStorageEngine(EventStorageEngine engine, Timings timings) {
        this.engine = engine;
        this.timings = timings;
    }

    @Override
    public CompletableFuture<AppendTransaction<?>> appendEvents(
            AppendCondition condition, ProcessingContext context, List<TaggedEventMessage<?>> events) {
        return engine.appendEvents(condition, context, events).thenApply(transaction -> timed(transaction, events.size()));
    }

    private <R> AppendTransaction<R> timed(AppendTransaction<R> transaction, int events) {
        return new AppendTransaction<>() {
            @Override
            public CompletableFuture<R> commit() {
                long start = System.nanoTime();
                return transaction.commit().whenComplete((_, failure) -> {
                    long took = System.nanoTime() - start;
                    if (failure == null) {
                        timings.time("append", took);
                        timings.count("events appended", events);
                    } else if (unwrapped(failure) instanceof AppendEventsTransactionRejectedException) {
                        timings.time("append, conflict", took);
                    }
                });
            }

            @Override
            public void rollback() {
                transaction.rollback();
            }

            @Override
            public CompletableFuture<ConsistencyMarker> afterCommit(R response) {
                return transaction.afterCommit(response);
            }
        };
    }

    private static Throwable unwrapped(Throwable failure) {
        return failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
    }

    @Override
    public MessageStream<EventMessage> source(SourcingCondition condition) {
        long start = System.nanoTime();
        var events = new AtomicLong();
        return engine.source(condition)
                .onNext(entry -> {
                    // The stream ends with a message that carries only where the read ended.
                    if (!(entry.message() instanceof TerminalEventMessage) && events.getAndIncrement() == 0) {
                        timings.time("read, first event", System.nanoTime() - start);
                    }
                })
                .onComplete(() -> {
                    long took = System.nanoTime() - start;
                    if (events.get() == 0) {
                        // Nothing matched: that answer is the first and the last.
                        timings.time("read, first event", took);
                    }
                    timings.time("read", took);
                    timings.count("events read", events.get());
                });
    }

    @Override
    public MessageStream<EventMessage> stream(StreamingCondition condition) {
        return engine.stream(condition).onNext(entry -> {
            var created = entry.message().timestamp();
            if (created != null) {
                timings.time("delivery", Duration.between(created, Instant.now()).toNanos());
            }
        });
    }

    @Override
    public CompletableFuture<TrackingToken> firstToken() {
        return engine.firstToken();
    }

    @Override
    public CompletableFuture<TrackingToken> latestToken() {
        return engine.latestToken();
    }

    @Override
    public CompletableFuture<TrackingToken> tokenAt(Instant at) {
        return engine.tokenAt(at);
    }

    @Override
    public void describeTo(ComponentDescriptor descriptor) {
        descriptor.describeWrapperOf(engine);
    }
}
