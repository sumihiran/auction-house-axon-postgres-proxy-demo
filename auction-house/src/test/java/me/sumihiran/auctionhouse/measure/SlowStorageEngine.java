package me.sumihiran.auctionhouse.measure;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.axonframework.common.infra.ComponentDescriptor;
import org.axonframework.eventsourcing.eventstore.AppendCondition;
import org.axonframework.eventsourcing.eventstore.ConsistencyMarker;
import org.axonframework.eventsourcing.eventstore.EventStorageEngine;
import org.axonframework.eventsourcing.eventstore.SourcingCondition;
import org.axonframework.eventsourcing.eventstore.TaggedEventMessage;
import org.axonframework.messaging.core.MessageStream;
import org.axonframework.messaging.core.unitofwork.ProcessingContext;
import org.axonframework.messaging.eventhandling.EventMessage;
import org.axonframework.messaging.eventhandling.processing.streaming.token.TrackingToken;
import org.axonframework.messaging.eventstreaming.StreamingCondition;

/**
 * {@link EventStorageEngine} that waits before every append, as a slower server would.
 */
final class SlowStorageEngine implements EventStorageEngine {

    private final EventStorageEngine engine;
    private final Duration appendDelay;

    /**
     * Create a new {@code SlowStorageEngine} around the given engine.
     *
     * @param engine the engine that does the work
     * @param appendDelay the wait before every append; none if zero
     */
    SlowStorageEngine(EventStorageEngine engine, Duration appendDelay) {
        this.engine = engine;
        this.appendDelay = appendDelay;
    }

    @Override
    public CompletableFuture<AppendTransaction<?>> appendEvents(
            AppendCondition condition, ProcessingContext context, List<TaggedEventMessage<?>> events) {
        return engine.appendEvents(condition, context, events).thenApply(this::slow);
    }

    private <R> AppendTransaction<R> slow(AppendTransaction<R> transaction) {
        return new AppendTransaction<>() {
            @Override
            public CompletableFuture<R> commit() {
                return appendDelay.isZero()
                        ? transaction.commit()
                        : CompletableFuture.runAsync(() -> {}, CompletableFuture.delayedExecutor(appendDelay.toNanos(), TimeUnit.NANOSECONDS))
                                .thenCompose(_ -> transaction.commit());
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

    @Override
    public MessageStream<EventMessage> source(SourcingCondition condition) {
        return engine.source(condition);
    }

    @Override
    public MessageStream<EventMessage> stream(StreamingCondition condition) {
        return engine.stream(condition);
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
