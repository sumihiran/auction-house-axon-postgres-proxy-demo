package me.sumihiran.auctionhouse;

import java.time.InstantSource;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Consumer;
import me.sumihiran.auctionhouse.commands.BiddingState;
import me.sumihiran.auctionhouse.commands.CommandHandlers;
import me.sumihiran.auctionhouse.commands.EmailChangeState;
import me.sumihiran.auctionhouse.commands.EmailState;
import me.sumihiran.auctionhouse.commands.ItemState;
import me.sumihiran.auctionhouse.commands.ParticipantState;
import me.sumihiran.auctionhouse.commands.RetryAfterConflict;
import me.sumihiran.auctionhouse.commands.SettlementState;
import me.sumihiran.auctionhouse.projections.Balances;
import me.sumihiran.auctionhouse.projections.OpenAuctions;
import me.sumihiran.auctionhouse.rules.Command.ChangeEmail;
import me.sumihiran.auctionhouse.rules.Command.PlaceBid;
import me.sumihiran.auctionhouse.rules.Command;
import me.sumihiran.auctionhouse.rules.Decision;
import me.sumihiran.auctionhouse.server.ServerConnection;
import org.axonframework.common.configuration.AxonConfiguration;
import org.axonframework.common.configuration.ComponentRegistry;
import org.axonframework.eventsourcing.configuration.EventSourcedEntityModule;
import org.axonframework.eventsourcing.configuration.EventSourcingConfigurer;
import org.axonframework.eventsourcing.eventstore.EventStore;
import org.axonframework.messaging.commandhandling.CommandBus;
import org.axonframework.messaging.commandhandling.configuration.CommandHandlingModule;
import org.axonframework.messaging.commandhandling.gateway.CommandGateway;
import org.axonframework.messaging.commandhandling.retry.RetryingCommandBus;
import org.axonframework.messaging.core.retry.AsyncRetryScheduler;
import org.axonframework.messaging.eventhandling.processing.streaming.StreamingEventProcessor;
import org.axonframework.messaging.eventhandling.processing.streaming.pooled.PooledStreamingEventProcessorsConfigurer;
import org.axonframework.messaging.eventhandling.processing.streaming.segmenting.EventTrackerStatus;

/**
 * The auction house application: command handling and projections on top of the events of one
 * server.
 *
 * <p>Commands go through the framework's command gateway to event-sourced handlers. A command that
 * meets a conflict is decided again, as described in {@link RetryAfterConflict}.
 */
public final class AuctionHouse implements AutoCloseable {

    /**
     * The order of the decorator that retries commands after a conflict. A decorator of the
     * {@link CommandBus} with a lower order is inside it and meets every attempt; one with a higher
     * order is outside and meets each command once.
     */
    public static final int RETRY_ORDER = 0;

    /**
     * The number of events a projection takes at once, if that many are waiting. With the
     * framework's default of 1, a projection handles only some hundred events a second and falls
     * behind.
     */
    private static final int EVENTS_TOGETHER = 100;

    private static final String OPEN_AUCTIONS = "open-auctions";

    private final Balances balances = new Balances();
    private final OpenAuctions openAuctions = new OpenAuctions();
    private final RetryAfterConflict retries = new RetryAfterConflict();
    private final ScheduledExecutorService retryThreads = Executors.newScheduledThreadPool(
            Runtime.getRuntime().availableProcessors(), Thread.ofPlatform().name("retry-", 0).daemon().factory());
    private final AxonConfiguration configuration;
    private final CommandGateway commands;

    private final long endAtStart;

    /**
     * Create a new {@code AuctionHouse}.
     *
     * <p>Connects to the server and starts the projections, which read all events from the
     * beginning.
     *
     * @param address the server's host name and gRPC port
     * @param clock tells when an auction is over
     */
    public AuctionHouse(String address, InstantSource clock) {
        this(address, clock, registry -> {});
    }

    /**
     * Create a new {@code AuctionHouse} with additions to its configuration, such as decorators
     * that observe its commands or its server.
     *
     * <p>Connects to the server and starts the projections, which read all events from the
     * beginning.
     *
     * @param address the server's host name and gRPC port
     * @param clock tells when an auction is over
     * @param additions registers what to add
     */
    public AuctionHouse(String address, InstantSource clock, Consumer<ComponentRegistry> additions) {
        configuration = EventSourcingConfigurer.create()
                .componentRegistry(registry -> ServerConnection.register(registry, address))
                // Around the framework's own bus, so that each attempt is a command of its own.
                .componentRegistry(registry -> registry.registerDecorator(CommandBus.class, RETRY_ORDER,
                        (config, name, bus) -> new RetryingCommandBus(bus, new AsyncRetryScheduler(retries, retryThreads))))
                .componentRegistry(additions)
                .registerEntity(EventSourcedEntityModule.autodetected(String.class, EmailState.class))
                .registerEntity(EventSourcedEntityModule.autodetected(ChangeEmail.Target.class, EmailChangeState.class))
                .registerEntity(EventSourcedEntityModule.autodetected(UUID.class, ParticipantState.class))
                .registerEntity(EventSourcedEntityModule.autodetected(UUID.class, ItemState.class))
                .registerEntity(EventSourcedEntityModule.autodetected(PlaceBid.Target.class, BiddingState.class))
                .registerEntity(EventSourcedEntityModule.autodetected(UUID.class, SettlementState.class))
                .registerCommandHandlingModule(CommandHandlingModule.named("commands")
                        .commandHandlers()
                        .autodetectedCommandHandlingComponent(config -> new CommandHandlers(clock)))
                .messaging(messaging -> messaging.eventProcessing(
                        processing -> processing.pooledStreaming(this::registerProjections)))
                .build();
        configuration.start();
        commands = configuration.getComponent(CommandGateway.class);
        endAtStart = configuration.getComponent(EventStore.class).latestToken(null).join().position().orElse(0);
    }

    private PooledStreamingEventProcessorsConfigurer registerProjections(PooledStreamingEventProcessorsConfigurer processors) {
        return processors
                // The events have no aggregate, so the framework handles them in order, one at a
                // time. More than one segment would only be idle.
                .defaults(processor -> processor.initialSegmentCount(1).batchSize(EVENTS_TOGETHER))
                .defaultProcessor(OPEN_AUCTIONS, handlers -> handlers.autodetected(config -> openAuctions))
                .defaultProcessor("balances", handlers -> handlers.autodetected(config -> balances));
    }

    /**
     * Decide on the given command and store the resulting events.
     *
     * <p>If events the decision depends on were stored in the meantime, the command is decided
     * again, up to five times. The returned future fails with an
     * {@code AppendEventsTransactionRejectedException} if the last attempt met a conflict too. Any
     * other failure leaves open whether the command's events were stored.
     *
     * @param command the command to decide on
     * @return a future with the decision
     */
    public CompletableFuture<Decision> send(Command command) {
        return commands.send(command).resultAs(Decision.class);
    }

    /**
     * Return the number of attempts at commands that failed because of a conflict so far.
     */
    public long conflicts() {
        return retries.conflicts();
    }

    /**
     * Return the position of the last event that had been stored when the auction house started.
     */
    long endAtStart() {
        return endAtStart;
    }

    /**
     * Return the position of the last event in the projection of open auctions, if it has any yet.
     */
    OptionalLong positionOfOpenAuctions() {
        return configuration.getComponents(StreamingEventProcessor.class).get(OPEN_AUCTIONS).processingStatus().values().stream()
                .map(EventTrackerStatus::getCurrentPosition).flatMapToLong(OptionalLong::stream).min();
    }

    /**
     * Return the projection of the participants' balances.
     */
    public Balances balances() {
        return balances;
    }

    /**
     * Return the projection of the auctions that are open.
     */
    public OpenAuctions openAuctions() {
        return openAuctions;
    }

    /**
     * Stop the projections, disconnect from the server, and drop any retries that are waiting.
     */
    @Override
    public void close() {
        configuration.shutdown();
        retryThreads.shutdownNow();
    }
}
