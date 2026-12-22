package me.sumihiran.auctionhouse.server;

import org.axonframework.axonserver.connector.AxonServerConfiguration;
import org.axonframework.axonserver.connector.AxonServerConnectionManager;
import org.axonframework.common.configuration.ComponentRegistry;
import org.axonframework.eventsourcing.eventstore.EventStorageEngine;
import org.axonframework.messaging.eventhandling.conversion.EventConverter;

/**
 * Registers the connection to a server that speaks Axon Server's protocol: Axon Postgres Proxy, or
 * Axon Server itself.
 *
 * <p>The connection is for events only. Commands and queries stay inside the application.
 */
public final class ServerConnection {

    private ServerConnection() {}

    /**
     * Register a connection to the given server.
     *
     * @param registry the registry of the application to connect
     * @param address the server's host name and gRPC port
     */
    public static void register(ComponentRegistry registry, String address) {
        var server = new AxonServerConfiguration();
        server.setServers(address);
        server.setComponentName("auction-house");
        registry.registerComponent(AxonServerConfiguration.class, config -> server)
                .registerComponent(EventStorageEngine.class, config -> new ConflictAwareStorageEngine(
                        config.getComponent(AxonServerConnectionManager.class).getConnection(server.getContext()),
                        config.getComponent(EventConverter.class)))
                // Commands and queries stay inside the application. By default both go through the
                // server, and the proxy handles events only.
                .disableEnhancer("org.axonframework.messaging.commandhandling.distributed.DistributedCommandBusConfigurationEnhancer")
                .disableEnhancer("org.axonframework.messaging.queryhandling.distributed.DistributedQueryBusConfigurationEnhancer")
                // Contacts AxonIQ, which a measured run must not do.
                .disableEnhancer("org.axonframework.update.UpdateCheckerConfigurationEnhancer");
    }
}
