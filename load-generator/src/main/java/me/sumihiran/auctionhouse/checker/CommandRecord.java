package me.sumihiran.auctionhouse.checker;

import java.util.Collection;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import me.sumihiran.auctionhouse.client.GivenUpException;
import me.sumihiran.auctionhouse.rules.Command;
import me.sumihiran.auctionhouse.rules.Decision;
import me.sumihiran.auctionhouse.rules.DomainEvent;

/**
 * Record of how commands ended, from the point of view of who sent them.
 *
 * <p>The {@link Checker} compares it with the store. Safe for use by several threads.
 */
public final class CommandRecord {

    private final Map<DomainEvent, Integer> accepted = new ConcurrentHashMap<>();
    private final Queue<Command> failed = new ConcurrentLinkedQueue<>();

    /**
     * Note the end of a command. Refusals and commands worn out by conflicts leave no events and are not kept.
     *
     * @param command the command that ended
     * @param decision the decision, or {@code null} if there is none
     * @param failure why there is no decision, or {@code null} if there is one
     */
    public void ended(Command command, Decision decision, Throwable failure) {
        if (decision instanceof Decision.Accepted(var events)) {
            events.forEach(event -> accepted.merge(event, 1, Integer::sum));
        } else if (failure != null && !isGivenUp(failure)) {
            failed.add(command);
        }
    }

    private static boolean isGivenUp(Throwable failure) {
        Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
        return cause instanceof GivenUpException;
    }

    /**
     * Return the events that have to be stored, and how often.
     */
    Map<DomainEvent, Integer> accepted() {
        return accepted;
    }

    /**
     * Return the commands whose events may or may not be stored.
     */
    Collection<Command> failed() {
        return failed;
    }
}
