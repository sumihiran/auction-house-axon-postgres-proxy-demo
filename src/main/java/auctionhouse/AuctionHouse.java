package auctionhouse;

import auctionhouse.commands.BiddingState;
import auctionhouse.commands.CommandHandlers;
import auctionhouse.commands.EmailState;
import auctionhouse.commands.ItemState;
import auctionhouse.commands.OwnerState;
import auctionhouse.projections.OpenAuctions;
import auctionhouse.rules.Command;
import auctionhouse.rules.Command.PlaceBid;
import auctionhouse.rules.Decision;
import auctionhouse.server.ServerConnection;
import java.time.InstantSource;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.axonframework.common.configuration.AxonConfiguration;
import org.axonframework.eventsourcing.configuration.EventSourcedEntityModule;
import org.axonframework.eventsourcing.configuration.EventSourcingConfigurer;
import org.axonframework.messaging.commandhandling.configuration.CommandHandlingModule;
import org.axonframework.messaging.commandhandling.gateway.CommandGateway;

/** The application: commands and projections on one server's events. */
public final class AuctionHouse implements AutoCloseable {

    private final OpenAuctions openAuctions = new OpenAuctions();
    private final AxonConfiguration configuration;
    private final CommandGateway commands;

    /**
     * Connects to a server and starts the projections, which read all events from the beginning.
     *
     * @param address the server's host name and gRPC port
     * @param clock   tells when an auction is over
     */
    public AuctionHouse(String address, InstantSource clock) {
        configuration = EventSourcingConfigurer.create()
                .componentRegistry(registry -> ServerConnection.register(registry, address))
                .registerEntity(EventSourcedEntityModule.autodetected(String.class, EmailState.class))
                .registerEntity(EventSourcedEntityModule.autodetected(UUID.class, OwnerState.class))
                .registerEntity(EventSourcedEntityModule.autodetected(UUID.class, ItemState.class))
                .registerEntity(EventSourcedEntityModule.autodetected(PlaceBid.Target.class, BiddingState.class))
                .registerCommandHandlingModule(CommandHandlingModule.named("commands")
                        .commandHandlers()
                        .autodetectedCommandHandlingComponent(config -> new CommandHandlers(clock)))
                .messaging(messaging -> messaging.eventProcessing(processing -> processing.pooledStreaming(
                        processors -> processors.defaultProcessor(
                                "open-auctions", handlers -> handlers.autodetected(config -> openAuctions)))))
                .build();
        configuration.start();
        commands = configuration.getComponent(CommandGateway.class);
    }

    /**
     * Decides on a command and stores its events.
     *
     * @return the decision, or an {@code AppendEventsTransactionRejectedException} if events the
     *     decision depends on were stored in the meantime. Any other failure leaves open whether
     *     the command's events were stored.
     */
    public CompletableFuture<Decision> send(Command command) {
        return commands.send(command).resultAs(Decision.class);
    }

    public OpenAuctions openAuctions() {
        return openAuctions;
    }

    @Override
    public void close() {
        configuration.shutdown();
    }
}
