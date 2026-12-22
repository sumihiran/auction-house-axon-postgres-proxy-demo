package me.sumihiran.auctionhouse.measure;

import java.util.concurrent.CompletableFuture;
import org.axonframework.common.infra.ComponentDescriptor;
import org.axonframework.messaging.commandhandling.CommandBus;
import org.axonframework.messaging.commandhandling.CommandHandler;
import org.axonframework.messaging.commandhandling.CommandMessage;
import org.axonframework.messaging.commandhandling.CommandResultMessage;
import org.axonframework.messaging.core.QualifiedName;
import org.axonframework.messaging.core.unitofwork.ProcessingContext;

/**
 * {@link CommandBus} that times each attempt at a command, from its dispatch to its result.
 *
 * <p>An attempt covers reading, deciding, and appending. This bus sits inside the retrying one, so
 * a retry after a conflict is an attempt of its own.
 */
final class TimedCommandBus implements CommandBus {

    private final CommandBus bus;
    private final Timings timings;

    TimedCommandBus(CommandBus bus, Timings timings) {
        this.bus = bus;
        this.timings = timings;
    }

    @Override
    public CompletableFuture<CommandResultMessage> dispatch(CommandMessage command, ProcessingContext context) {
        long start = System.nanoTime();
        String name = "attempt " + command.payloadType().getSimpleName();
        return bus.dispatch(command, context).whenComplete((_, failure) ->
                timings.time(failure == null ? name : name + ", failed", System.nanoTime() - start));
    }

    @Override
    public TimedCommandBus subscribe(QualifiedName name, CommandHandler handler) {
        bus.subscribe(name, handler);
        return this;
    }

    @Override
    public void describeTo(ComponentDescriptor descriptor) {
        descriptor.describeWrapperOf(bus);
    }
}
