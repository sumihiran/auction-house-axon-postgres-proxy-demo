package auctionhouse.rules;

import java.util.List;

/**
 * What a decision needs to know, built up from events in the order they happened. A model skips
 * events that don't concern it, so several can be built from one read.
 */
interface Model {

    void apply(DomainEvent event);

    static void replay(List<DomainEvent> history, Model... models) {
        for (DomainEvent event : history) {
            for (Model model : models) {
                model.apply(event);
            }
        }
    }
}
