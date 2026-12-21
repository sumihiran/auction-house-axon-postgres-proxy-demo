package auctionhouse;

import auctionhouse.checker.CommandRecord;
import auctionhouse.commands.BiddingState;
import auctionhouse.commands.CommandHandlers;
import auctionhouse.commands.EmailChangeState;
import auctionhouse.commands.EmailState;
import auctionhouse.commands.ItemState;
import auctionhouse.commands.ParticipantState;
import auctionhouse.commands.RetryAfterConflict;
import auctionhouse.commands.SettlementState;
import auctionhouse.measure.TimedCommandBus;
import auctionhouse.measure.Timings;
import auctionhouse.projections.Balances;
import auctionhouse.projections.OpenAuctions;
import auctionhouse.rules.Command;
import auctionhouse.rules.Command.ChangeEmail;
import auctionhouse.rules.Command.PlaceBid;
import auctionhouse.rules.Decision;
import auctionhouse.server.ServerConnection;
import java.time.Duration;
import java.time.InstantSource;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.axonframework.common.configuration.AxonConfiguration;
import org.axonframework.eventsourcing.configuration.EventSourcedEntityModule;
import org.axonframework.eventsourcing.configuration.EventSourcingConfigurer;
import org.axonframework.messaging.commandhandling.CommandBus;
import org.axonframework.messaging.commandhandling.configuration.CommandHandlingModule;
import org.axonframework.messaging.commandhandling.gateway.CommandGateway;
import org.axonframework.messaging.commandhandling.retry.RetryingCommandBus;
import org.axonframework.messaging.core.retry.AsyncRetryScheduler;
import org.axonframework.messaging.eventhandling.processing.streaming.pooled.PooledStreamingEventProcessorsConfigurer;

/** The application: commands and projections on one server's events. */
public final class AuctionHouse implements AutoCloseable {

    /**
     * How many events a projection takes at once, if that many are waiting. With the framework's
     * default of 1, it handles only some hundred events a second and falls behind.
     */
    private static final int EVENTS_TOGETHER = 100;

    private final Balances balances = new Balances();
    private final OpenAuctions openAuctions = new OpenAuctions();
    private final CommandRecord record = new CommandRecord();
    private final RetryAfterConflict retries = new RetryAfterConflict();
    private final ScheduledExecutorService retryThreads = Executors.newScheduledThreadPool(
            Runtime.getRuntime().availableProcessors(), Thread.ofPlatform().name("retry-", 0).daemon().factory());
    private final Timings timings;
    private final AxonConfiguration configuration;
    private final CommandGateway commands;

    /**
     * Connects to a server and starts the projections, which read all events from the beginning.
     *
     * @param address the server's host name and gRPC port
     * @param clock   tells when an auction is over
     */
    public AuctionHouse(String address, InstantSource clock) {
        this(address, clock, new Timings(), Duration.ZERO);
    }

    /**
     * Connects to a server, timing what it does.
     *
     * @param timings     where reads, appends, and attempts at commands are timed
     * @param appendDelay a wait before every append, to check the timings; zero in a real run
     */
    public AuctionHouse(String address, InstantSource clock, Timings timings, Duration appendDelay) {
        this.timings = timings;
        configuration = EventSourcingConfigurer.create()
                .componentRegistry(registry -> ServerConnection.register(registry, address, timings, appendDelay))
                // Decorators of a lower order wrap the bus first, so this one times every attempt and
                // the retrying one goes around it.
                .componentRegistry(registry -> registry.registerDecorator(CommandBus.class, -1,
                        (config, name, bus) -> new TimedCommandBus(bus, timings)))
                // Around everything else, so that each attempt is a command of its own.
                .componentRegistry(registry -> registry.registerDecorator(CommandBus.class, 0,
                        (config, name, bus) -> new RetryingCommandBus(bus, new AsyncRetryScheduler(retries, retryThreads))))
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
    }

    private PooledStreamingEventProcessorsConfigurer registerProjections(PooledStreamingEventProcessorsConfigurer processors) {
        return processors
                // The events have no aggregate, so the framework handles them in order, one at a
                // time. More than one segment would only be idle.
                .defaults(processor -> processor.initialSegmentCount(1).batchSize(EVENTS_TOGETHER))
                .defaultProcessor("open-auctions", handlers -> handlers.autodetected(config -> openAuctions))
                .defaultProcessor("balances", handlers -> handlers.autodetected(config -> balances));
    }

    /**
     * Decides on a command and stores its events. If events the decision depends on were stored in
     * the meantime, it decides again, up to five times.
     *
     * @return the decision, or an {@code AppendEventsTransactionRejectedException} if the last
     *     attempt was in vain too. Any other failure leaves open whether the command's events were
     *     stored.
     */
    public CompletableFuture<Decision> send(Command command) {
        return commands.send(command).resultAs(Decision.class)
                .whenComplete((decision, failure) -> record.ended(command, decision, failure));
    }

    /** How many attempts at a command were in vain so far, because of a conflict. */
    public long conflicts() {
        return retries.conflicts();
    }

    /** Where what the server does is timed. */
    public Timings timings() {
        return timings;
    }

    /** How all commands ended so far. */
    public CommandRecord record() {
        return record;
    }

    public Balances balances() {
        return balances;
    }

    public OpenAuctions openAuctions() {
        return openAuctions;
    }

    @Override
    public void close() {
        configuration.shutdown();
        retryThreads.shutdownNow();
    }
}
