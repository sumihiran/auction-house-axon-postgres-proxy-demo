package me.sumihiran.auctionhouse.rules;

import java.util.List;

/**
 * The outcome of applying the {@link Rules} to a {@link Command}.
 */
public sealed interface Decision {

    /**
     * The command is allowed, and the given events record what it changes.
     *
     * @param events the events to store; empty if nothing is left to do
     */
    record Accepted(List<DomainEvent> events) implements Decision {
        public Accepted {
            events = List.copyOf(events);
        }
    }

    /**
     * The command is not allowed, and leaves no events.
     *
     * @param reason why the rules refuse the command
     */
    record Refused(Refusal reason) implements Decision {}

    /**
     * Create a decision that allows a command.
     *
     * @param events the events to store, if any
     * @return the {@link Accepted} decision
     */
    static Decision accept(DomainEvent... events) {
        return new Accepted(List.of(events));
    }

    /**
     * Create a decision that refuses a command.
     *
     * @param reason why the rules refuse the command
     * @return the {@link Refused} decision
     */
    static Decision refuse(Refusal reason) {
        return new Refused(reason);
    }
}
