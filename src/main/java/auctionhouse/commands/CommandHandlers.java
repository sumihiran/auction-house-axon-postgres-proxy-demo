package auctionhouse.commands;

import auctionhouse.rules.Command.ChangeEmail;
import auctionhouse.rules.Command.DepositMoney;
import auctionhouse.rules.Command.OpenAuction;
import auctionhouse.rules.Command.PlaceBid;
import auctionhouse.rules.Command.RegisterItem;
import auctionhouse.rules.Command.RegisterParticipant;
import auctionhouse.rules.Command.SettleAuction;
import auctionhouse.rules.Decision;
import auctionhouse.rules.Decision.Accepted;
import auctionhouse.rules.Rules;
import java.time.InstantSource;
import org.axonframework.messaging.commandhandling.annotation.CommandHandler;
import org.axonframework.messaging.eventhandling.gateway.EventAppender;
import org.axonframework.modelling.annotation.InjectEntity;

/**
 * Takes each command to the rules, with what they decide on. The framework has read that from the
 * stored events, and stores the new ones only if nothing was added to what it read.
 */
public class CommandHandlers {

    private final InstantSource clock;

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
