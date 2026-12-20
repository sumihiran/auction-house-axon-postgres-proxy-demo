package auctionhouse.rules;

import java.util.List;

/** What the rules make of a command. */
public sealed interface Decision {

    /** The command is allowed, and these events record it. There are none if nothing is left to do. */
    record Accepted(List<DomainEvent> events) implements Decision {
        public Accepted {
            events = List.copyOf(events);
        }
    }

    record Refused(Refusal reason) implements Decision {}

    static Decision accept(DomainEvent... events) {
        return new Accepted(List.of(events));
    }

    static Decision refuse(Refusal reason) {
        return new Refused(reason);
    }
}
