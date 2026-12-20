package auctionhouse.checker;

import auctionhouse.rules.Command;
import auctionhouse.rules.Decision;
import auctionhouse.rules.DomainEvent;
import java.util.Collection;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.axonframework.eventsourcing.eventstore.AppendEventsTransactionRejectedException;

/** How the application's commands ended, as it saw it. The store has to agree. */
public final class CommandRecord {

    private final Map<DomainEvent, Integer> accepted = new ConcurrentHashMap<>();
    private final Queue<Command> failed = new ConcurrentLinkedQueue<>();

    /**
     * Notes the end of a command.
     *
     * @param decision the decision, or {@code null} if there is none
     * @param failure  why there is no decision, or {@code null} if there is one
     */
    public void ended(Command command, Decision decision, Throwable failure) {
        if (decision instanceof Decision.Accepted(var events)) {
            events.forEach(event -> accepted.merge(event, 1, Integer::sum));
        } else if (failure != null && !isConflict(failure)) {
            failed.add(command);
        }
    }

    private static boolean isConflict(Throwable failure) {
        Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
        return cause instanceof AppendEventsTransactionRejectedException;
    }

    /** The events that have to be stored, and how often. */
    Map<DomainEvent, Integer> accepted() {
        return accepted;
    }

    /** The commands whose events may be stored or not. */
    Collection<Command> failed() {
        return failed;
    }
}
