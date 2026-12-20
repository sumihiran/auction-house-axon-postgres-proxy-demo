package auctionhouse.rules;

import static auctionhouse.rules.Decision.accept;
import static auctionhouse.rules.Decision.refuse;

import auctionhouse.rules.Command.ChangeEmail;
import auctionhouse.rules.Command.DepositMoney;
import auctionhouse.rules.Command.OpenAuction;
import auctionhouse.rules.Command.PlaceBid;
import auctionhouse.rules.Command.RegisterItem;
import auctionhouse.rules.Command.RegisterParticipant;
import auctionhouse.rules.Command.SettleAuction;
import auctionhouse.rules.DomainEvent.AuctionClosedUnsold;
import auctionhouse.rules.DomainEvent.AuctionOpened;
import auctionhouse.rules.DomainEvent.AuctionSettled;
import auctionhouse.rules.DomainEvent.BidPlaced;
import auctionhouse.rules.DomainEvent.EmailChanged;
import auctionhouse.rules.DomainEvent.ItemRegistered;
import auctionhouse.rules.DomainEvent.MoneyDeposited;
import auctionhouse.rules.DomainEvent.ParticipantRegistered;
import java.time.Instant;
import java.util.List;

/** The rules of the auction house, as functions from what happened to a decision. */
public final class Rules {

    private Rules() {}

    /**
     * Decides on a command.
     *
     * @param history the events the command reads, oldest first; others do no harm
     * @param now     the time an auction's closing time is compared with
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

    public static Decision decide(RegisterParticipant command, EmailAddress email) {
        if (email.isTaken()) {
            return refuse(Refusal.EMAIL_TAKEN);
        }
        return accept(
                new ParticipantRegistered(command.participant(), command.email()),
                new MoneyDeposited(command.participant(), command.openingDeposit()));
    }

    public static Decision decide(ChangeEmail command, Participant participant, EmailAddress newEmail) {
        if (!participant.isRegistered()) {
            return refuse(Refusal.UNKNOWN_PARTICIPANT);
        }
        if (newEmail.isTaken()) {
            return refuse(Refusal.EMAIL_TAKEN);
        }
        return accept(new EmailChanged(command.participant(), participant.email(), command.newEmail()));
    }

    public static Decision decide(DepositMoney command, Participant participant) {
        if (!participant.isRegistered()) {
            return refuse(Refusal.UNKNOWN_PARTICIPANT);
        }
        return accept(new MoneyDeposited(command.participant(), command.amount()));
    }

    public static Decision decide(RegisterItem command, Participant owner) {
        if (!owner.isRegistered()) {
            return refuse(Refusal.UNKNOWN_PARTICIPANT);
        }
        return accept(new ItemRegistered(command.item(), command.owner(), command.name()));
    }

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
