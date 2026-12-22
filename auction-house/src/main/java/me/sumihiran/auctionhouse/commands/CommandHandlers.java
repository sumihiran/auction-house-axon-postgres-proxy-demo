package me.sumihiran.auctionhouse.commands;

import java.time.InstantSource;
import me.sumihiran.auctionhouse.rules.Command.ChangeEmail;
import me.sumihiran.auctionhouse.rules.Command.DepositMoney;
import me.sumihiran.auctionhouse.rules.Command.OpenAuction;
import me.sumihiran.auctionhouse.rules.Command.PlaceBid;
import me.sumihiran.auctionhouse.rules.Command.RegisterItem;
import me.sumihiran.auctionhouse.rules.Command.RegisterParticipant;
import me.sumihiran.auctionhouse.rules.Command.SettleAuction;
import me.sumihiran.auctionhouse.rules.Decision;
import me.sumihiran.auctionhouse.rules.Decision.Accepted;
import me.sumihiran.auctionhouse.rules.Rules;
import org.axonframework.messaging.commandhandling.annotation.CommandHandler;
import org.axonframework.messaging.eventhandling.gateway.EventAppender;
import org.axonframework.modelling.annotation.InjectEntity;

/**
 * Handlers that pass each command to the {@link Rules}, along with the state it is decided on.
 *
 * <p>The framework builds that state from the stored events, and stores the new events only if
 * nothing was added to what it read.
 */
public class CommandHandlers {

    private final InstantSource clock;

    /**
     * Create new {@code CommandHandlers}.
     *
     * @param clock tells when an auction is over
     */
    public CommandHandlers(InstantSource clock) {
        this.clock = clock;
    }

    @CommandHandler
    Decision handle(RegisterParticipant command, @InjectEntity EmailState state, EventAppender events) {
        return store(Rules.decide(command, state.email), events);
    }

    @CommandHandler
    Decision handle(RegisterItem command, @InjectEntity ParticipantState state, EventAppender events) {
        return store(Rules.decide(command, state.participant), events);
    }

    @CommandHandler
    Decision handle(OpenAuction command, @InjectEntity ItemState state, EventAppender events) {
        return store(Rules.decide(command, state.item), events);
    }

    @CommandHandler
    Decision handle(ChangeEmail command, @InjectEntity EmailChangeState state, EventAppender events) {
        return store(Rules.decide(command, state.participant, state.newEmail), events);
    }

    @CommandHandler
    Decision handle(DepositMoney command, @InjectEntity ParticipantState state, EventAppender events) {
        return store(Rules.decide(command, state.participant), events);
    }

    @CommandHandler
    Decision handle(SettleAuction command, @InjectEntity SettlementState state, EventAppender events) {
        return store(Rules.decide(command, state.auction, clock.instant()), events);
    }

    @CommandHandler
    Decision handle(PlaceBid command, @InjectEntity BiddingState state, EventAppender events) {
        return store(Rules.decide(command, state.auction, state.bidder, state.wallet, clock.instant()), events);
    }

    private static Decision store(Decision decision, EventAppender events) {
        if (decision instanceof Accepted accepted) {
            events.append(accepted.events());
        }
        return decision;
    }
}
