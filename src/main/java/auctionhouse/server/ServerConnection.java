package auctionhouse.server;

import auctionhouse.measure.Timings;
import java.time.Duration;
import org.axonframework.axonserver.connector.AxonServerConfiguration;
import org.axonframework.axonserver.connector.AxonServerConnectionManager;
import org.axonframework.common.configuration.ComponentRegistry;
import org.axonframework.eventsourcing.eventstore.EventStorageEngine;
import org.axonframework.messaging.eventhandling.conversion.EventConverter;

/**
 * Stores the application's events on a server that speaks Axon Server's protocol: Axon Postgres
 * Proxy, or Axon Server itself.
 */
public final class ServerConnection {

    private ServerConnection() {}

    /** Registers the connection, timing nothing that is looked at. */
    public static void register(ComponentRegistry registry, String address) {
        register(registry, address, new Timings(), Duration.ZERO);
    }

    /**
     * Registers the connection.
     *
     * @param address     the server's host name and gRPC port
     * @param timings     where the server's reads and appends are timed
     * @param appendDelay a wait before every append, to check the timings; zero in a real run
     */
    public static void register(ComponentRegistry registry, String address, Timings timings, Duration appendDelay) {
        var server = new AxonServerConfiguration();
        server.setServers(address);
        server.setComponentName("auction-house");
        registry.registerComponent(AxonServerConfiguration.class, config -> server)
                .registerComponent(EventStorageEngine.class, config -> new TimedStorageEngine(new ConflictAwareStorageEngine(
                        config.getComponent(AxonServerConnectionManager.class).getConnection(server.getContext()),
                        config.getComponent(EventConverter.class)), timings, appendDelay))
                // Commands and queries stay inside the application. By default both go through the
                // server, and the proxy handles events only.
                .disableEnhancer("org.axonframework.messaging.commandhandling.distributed.DistributedCommandBusConfigurationEnhancer")
                .disableEnhancer("org.axonframework.messaging.queryhandling.distributed.DistributedQueryBusConfigurationEnhancer")
                // Contacts AxonIQ, which a measured run must not do.
                .disableEnhancer("org.axonframework.update.UpdateCheckerConfigurationEnhancer");
    }
}
