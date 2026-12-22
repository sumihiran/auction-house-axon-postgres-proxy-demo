package me.sumihiran.auctionhouse.rules;

import java.util.List;

/**
 * State that a decision depends on, built up from events in the order they happened.
 *
 * <p>A model skips events that don't concern it, so that several models can be built from the same
 * read.
 */
interface Model {

    /**
     * Update this model with the given event, or skip the event if it doesn't concern this model.
     *
     * @param event the next event
     */
    void apply(DomainEvent event);

    /**
     * Apply all given events to each of the given models.
     *
     * @param history the events, oldest first
     * @param models the models to build up
     */
    static void replay(List<DomainEvent> history, Model... models) {
        for (DomainEvent event : history) {
            for (Model model : models) {
                model.apply(event);
            }
        }
    }
}
