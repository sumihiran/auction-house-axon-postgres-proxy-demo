package me.sumihiran.auctionhouse.rules;

import static me.sumihiran.auctionhouse.rules.Decision.accept;
import static me.sumihiran.auctionhouse.rules.Decision.refuse;

import java.time.Instant;
import java.util.List;
import me.sumihiran.auctionhouse.rules.Command.ChangeEmail;
import me.sumihiran.auctionhouse.rules.Command.DepositMoney;
import me.sumihiran.auctionhouse.rules.Command.OpenAuction;
import me.sumihiran.auctionhouse.rules.Command.PlaceBid;
import me.sumihiran.auctionhouse.rules.Command.RegisterItem;
import me.sumihiran.auctionhouse.rules.Command.RegisterParticipant;
import me.sumihiran.auctionhouse.rules.Command.SettleAuction;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionClosedUnsold;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionOpened;
import me.sumihiran.auctionhouse.rules.DomainEvent.AuctionSettled;
import me.sumihiran.auctionhouse.rules.DomainEvent.BidPlaced;
import me.sumihiran.auctionhouse.rules.DomainEvent.EmailChanged;
import me.sumihiran.auctionhouse.rules.DomainEvent.ItemRegistered;
import me.sumihiran.auctionhouse.rules.DomainEvent.MoneyDeposited;
import me.sumihiran.auctionhouse.rules.DomainEvent.ParticipantRegistered;

/**
 * The rules of the auction house, as functions from what happened to a {@link Decision}.
 *
 * <p>The methods for a single command take the models that the command is decided on.
 * {@link #decide(Command, List, Instant)} builds those models from events first.
 */
public final class Rules {

    private Rules() {}

    /**
     * Decide on any command, given the events that it depends on.
     *
     * @param command the command to decide on
     * @param history the events the command reads, oldest first; unrelated events do no harm
     * @param now the time to compare an auction's closing time with
     * @return the decision
     */
    public static Decision decide(Command command, List<DomainEvent> history, Instant now) {
        return switch (command) {
            case RegisterParticipant register -> {
                var email = new EmailAddress(register.email());
                Model.replay(history, email);
                yield decide(register, email);
            }
            case ChangeEmail change -> {
                var participant = new Participant(change.participant());
                var email = new EmailAddress(change.newEmail());
                Model.replay(history, participant, email);
                yield decide(change, participant, email);
            }
            case DepositMoney deposit -> {
                var participant = new Participant(deposit.participant());
                Model.replay(history, participant);
                yield decide(deposit, participant);
            }
            case RegisterItem register -> {
                var owner = new Participant(register.owner());
                Model.replay(history, owner);
                yield decide(register, owner);
            }
            case OpenAuction open -> {
                var item = new Item(open.item());
                Model.replay(history, item);
                yield decide(open, item);
            }
            case PlaceBid bid -> {
                var auction = new Auction(bid.auction());
                var bidder = new Participant(bid.bidder());
                var wallet = new Wallet(bid.bidder());
                Model.replay(history, auction, bidder, wallet);
                yield decide(bid, auction, bidder, wallet, now);
            }
            case SettleAuction settle -> {
                var auction = new Auction(settle.auction());
                Model.replay(history, auction);
                yield decide(settle, auction, now);
            }
        };
    }

    /**
     * Decide on the registration of a participant, which needs an email address that is free.
     *
     * @param command the command to decide on
     * @param email the address asked for
     * @return the decision
     */
    public static Decision decide(RegisterParticipant command, EmailAddress email) {
        if (email.isTaken()) {
            return refuse(Refusal.EMAIL_TAKEN);
        }
        return accept(
                new ParticipantRegistered(command.participant(), command.email()),
                new MoneyDeposited(command.participant(), command.openingDeposit()));
    }

    /**
     * Decide on a change of email address, which needs a known participant and an address that is
     * free.
     *
     * @param command the command to decide on
     * @param participant the participant whose address changes
     * @param newEmail the address asked for
     * @return the decision
     */
    public static Decision decide(ChangeEmail command, Participant participant, EmailAddress newEmail) {
        if (!participant.isRegistered()) {
            return refuse(Refusal.UNKNOWN_PARTICIPANT);
        }
        if (newEmail.isTaken()) {
            return refuse(Refusal.EMAIL_TAKEN);
        }
        return accept(new EmailChanged(command.participant(), participant.email(), command.newEmail()));
    }

    /**
     * Decide on a deposit, which needs a known participant.
     *
     * @param command the command to decide on
     * @param participant the participant to credit
     * @return the decision
     */
    public static Decision decide(DepositMoney command, Participant participant) {
        if (!participant.isRegistered()) {
            return refuse(Refusal.UNKNOWN_PARTICIPANT);
        }
        return accept(new MoneyDeposited(command.participant(), command.amount()));
    }

    /**
     * Decide on the registration of an item, which needs a known owner.
     *
     * @param command the command to decide on
     * @param owner the participant who is to own the item
     * @return the decision
     */
    public static Decision decide(RegisterItem command, Participant owner) {
        if (!owner.isRegistered()) {
            return refuse(Refusal.UNKNOWN_PARTICIPANT);
        }
        return accept(new ItemRegistered(command.item(), command.owner(), command.name()));
    }

    /**
     * Decide on opening an auction, which needs a known item that the seller owns and that isn't
     * up for auction.
     *
     * @param command the command to decide on
     * @param item the item to sell
     * @return the decision
     */
    public static Decision decide(OpenAuction command, Item item) {
        if (!item.isRegistered()) {
            return refuse(Refusal.UNKNOWN_ITEM);
        }
        if (!item.isOwnedBy(command.seller())) {
            return refuse(Refusal.NOT_THE_OWNER);
        }
        if (item.isUpForAuction()) {
            return refuse(Refusal.ALREADY_UP_FOR_AUCTION);
        }
        return accept(new AuctionOpened(
                command.auction(), command.item(), command.seller(), command.minimumPrice(), command.closesAt()));
    }

    /**
     * Decide on a bid, which has to come in time, beat the leading bid, and be covered by the
     * bidder's available money.
     *
     * <p>The seller can't bid, and neither can the participant who already leads.
     *
     * @param command the command to decide on
     * @param auction the auction to bid on
     * @param bidder the participant who bids
     * @param wallet the bidder's money
     * @param now the time to compare the auction's closing time with
     * @return the decision
     */
    public static Decision decide(PlaceBid command, Auction auction, Participant bidder, Wallet wallet, Instant now) {
        if (!auction.isOpened()) {
            return refuse(Refusal.UNKNOWN_AUCTION);
        }
        if (!bidder.isRegistered()) {
            return refuse(Refusal.UNKNOWN_PARTICIPANT);
        }
        if (auction.isClosed() || auction.hasReachedClosingTime(now)) {
            return refuse(Refusal.AUCTION_OVER);
        }
        if (command.bidder().equals(auction.seller())) {
            return refuse(Refusal.BIDDER_IS_SELLER);
        }
        if (command.bidder().equals(auction.leader())) {
            return refuse(Refusal.ALREADY_LEADING);
        }
        if (auction.isTooLow(command.amount())) {
            return refuse(Refusal.BID_TOO_LOW);
        }
        if (command.amount() > wallet.available()) {
            return refuse(Refusal.NOT_ENOUGH_MONEY);
        }
        return accept(new BidPlaced(command.auction(), command.bidder(), command.amount(), auction.leader()));
    }

    /**
     * Decide on closing an auction, which has to have reached its closing time.
     *
     * <p>An auction that is closed already is accepted without any events, so that a settlement
     * can be repeated safely.
     *
     * @param command the command to decide on
     * @param auction the auction to close
     * @param now the time to compare the auction's closing time with
     * @return the decision
     */
    public static Decision decide(SettleAuction command, Auction auction, Instant now) {
        if (!auction.isOpened()) {
            return refuse(Refusal.UNKNOWN_AUCTION);
        }
        if (auction.isClosed()) {
            return accept();
        }
        if (!auction.hasReachedClosingTime(now)) {
            return refuse(Refusal.STILL_OPEN);
        }
        BidPlaced winning = auction.leadingBid();
        if (winning == null) {
            return accept(new AuctionClosedUnsold(command.auction(), auction.item()));
        }
        return accept(new AuctionSettled(
                command.auction(), auction.item(), auction.seller(), winning.bidder(), winning.amount()));
    }
}
