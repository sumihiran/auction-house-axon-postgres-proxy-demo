package me.sumihiran.auctionhouse.checker;

import static me.sumihiran.auctionhouse.checker.Problem.Promise.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import me.sumihiran.auctionhouse.checker.Problem.Promise;
import me.sumihiran.auctionhouse.projections.Balances.Balance;
import me.sumihiran.auctionhouse.projections.OpenAuctions.OpenAuction;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.rules.DomainEvent.*;

/**
 * Books of the auction house, kept in plain collections over all events in order.
 *
 * <p>Uses none of the rules' own models, so that a mistake in those can't hide here too. After a
 * problem the books go on as well as they can, and one wrong event can lead to several problems.
 */
final class Books {

    private final Map<UUID, Long> money = new HashMap<>();
    private final Map<UUID, Long> reserved = new HashMap<>();
    private final Map<String, UUID> holders = new HashMap<>();
    private final Map<UUID, UUID> owners = new HashMap<>();
    private final Map<UUID, AuctionOpened> open = new HashMap<>();
    private final Map<UUID, BidPlaced> leading = new HashMap<>();
    private final Set<UUID> closed = new HashSet<>();
    private final Set<UUID> itemsUpForAuction = new HashSet<>();
    private final List<Problem> problems = new ArrayList<>();

    List<Problem> problems() {
        return problems;
    }

    Map<UUID, Balance> balances() {
        return money.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> {
            long held = reserved.getOrDefault(entry.getKey(), 0L);
            return new Balance(entry.getValue() - held, held);
        }));
    }

    Map<UUID, OpenAuction> openAuctions() {
        return open.values().stream().collect(Collectors.toMap(AuctionOpened::auction, terms -> {
            BidPlaced bid = leading.get(terms.auction());
            return new OpenAuction(terms.auction(), terms.closesAt(), terms.minimumPrice(),
                    bid == null ? 0 : bid.amount(), bid == null ? null : bid.bidder());
        }));
    }

    /**
     * Enter the next event, and note any problem with it.
     *
     * @param event the next event, in the order of the store
     */
    void enter(DomainEvent event) {
        switch (event) {
            case ParticipantRegistered e -> {
                expect(money.putIfAbsent(e.participant(), 0L) == null, AN_ADDRESS_HAS_ONE_HOLDER, "registered twice", e);
                expect(holders.put(e.email(), e.participant()) == null, AN_ADDRESS_HAS_ONE_HOLDER, "address taken", e);
            }
            case EmailChanged e -> {
                expectParticipant(e.participant(), e);
                expect(holders.remove(e.oldEmail(), e.participant()), AN_ADDRESS_HAS_ONE_HOLDER, "not their address", e);
                expect(holders.put(e.newEmail(), e.participant()) == null, AN_ADDRESS_HAS_ONE_HOLDER, "address taken", e);
            }
            case MoneyDeposited e -> {
                expectParticipant(e.participant(), e);
                money.merge(e.participant(), e.amount(), Long::sum);
            }
            case ItemRegistered e -> {
                expectParticipant(e.owner(), e);
                expect(owners.putIfAbsent(e.item(), e.owner()) == null, AN_ITEM_IS_IN_ONE_PLACE, "registered twice", e);
            }
            case AuctionOpened e -> openAuction(e);
            case BidPlaced e -> placeBid(e);
            case AuctionSettled e -> {
                if (isOpen(e.auction(), e)) {
                    AuctionOpened terms = open.get(e.auction());
                    BidPlaced winning = leading.get(e.auction());
                    expect(winning != null && e.equals(new AuctionSettled(
                                    e.auction(), terms.item(), terms.seller(), winning.bidder(), winning.amount())),
                            THE_HIGHEST_BID_WINS, "not what the highest bid says, " + winning, e);
                    close(e.auction());
                    money.merge(e.winner(), -e.price(), Long::sum);
                    money.merge(e.seller(), e.price(), Long::sum);
                    expectEnoughMoney(e.winner(), e);
                    owners.put(e.item(), e.winner());
                }
            }
            case AuctionClosedUnsold e -> {
                if (isOpen(e.auction(), e)) {
                    expect(!leading.containsKey(e.auction()), THE_HIGHEST_BID_WINS, "somebody had bid", e);
                    expect(e.item().equals(open.get(e.auction()).item()), AN_ITEM_IS_IN_ONE_PLACE, "another item", e);
                    close(e.auction());
                }
            }
        }
    }

    private void openAuction(AuctionOpened e) {
        UUID owner = owners.get(e.item());
        if (owner == null) {
            report(NOTHING_IS_UNKNOWN, "unknown item", e);
        } else {
            expect(owner.equals(e.seller()), AN_ITEM_IS_IN_ONE_PLACE, "sold by somebody else than its owner", e);
        }
        expect(itemsUpForAuction.add(e.item()), AN_ITEM_IS_IN_ONE_PLACE, "in two open auctions", e);
        if (closed.contains(e.auction()) || open.putIfAbsent(e.auction(), e) != null) {
            report(THE_HIGHEST_BID_WINS, "opened twice", e);
        }
    }

    private void placeBid(BidPlaced e) {
        expectParticipant(e.bidder(), e);
        if (!isOpen(e.auction(), e)) {
            return;
        }
        AuctionOpened terms = open.get(e.auction());
        BidPlaced before = leading.put(e.auction(), e);
        expect(!e.bidder().equals(terms.seller()), THE_HIGHEST_BID_WINS, "a bid of the seller", e);
        expect(e.amount() >= terms.minimumPrice(), THE_HIGHEST_BID_WINS, "below the minimum price", e);
        if (before == null) {
            expect(e.previousBidder() == null, THE_HIGHEST_BID_WINS, "overtakes a bid that isn't there", e);
        } else {
            expect(e.amount() > before.amount(), THE_HIGHEST_BID_WINS, "not higher than " + before, e);
            expect(before.bidder().equals(e.previousBidder()), THE_HIGHEST_BID_WINS, "overtakes another bid, " + before, e);
            expect(!before.bidder().equals(e.bidder()), THE_HIGHEST_BID_WINS, "a bid of the leader", e);
            reserved.merge(before.bidder(), -before.amount(), Long::sum);
        }
        reserved.merge(e.bidder(), e.amount(), Long::sum);
        expectEnoughMoney(e.bidder(), e);
    }

    private boolean isOpen(UUID auction, DomainEvent event) {
        if (open.containsKey(auction)) {
            return true;
        }
        if (closed.contains(auction)) {
            report(THE_HIGHEST_BID_WINS, "the auction is closed", event);
        } else {
            report(NOTHING_IS_UNKNOWN, "unknown auction", event);
        }
        return false;
    }

    private void close(UUID auction) {
        itemsUpForAuction.remove(open.remove(auction).item());
        closed.add(auction);
        BidPlaced winning = leading.remove(auction);
        if (winning != null) {
            reserved.merge(winning.bidder(), -winning.amount(), Long::sum);
        }
    }

    private void expectParticipant(UUID participant, DomainEvent event) {
        expect(money.containsKey(participant), NOTHING_IS_UNKNOWN, "unknown participant", event);
    }

    private void expectEnoughMoney(UUID participant, DomainEvent event) {
        long available = money.getOrDefault(participant, 0L) - reserved.getOrDefault(participant, 0L);
        expect(available >= 0, MONEY_IS_SPENT_ONCE, "leaves them " + available, event);
    }

    private void expect(boolean right, Promise promise, String otherwise, DomainEvent event) {
        if (!right) {
            report(promise, otherwise, event);
        }
    }

    private void report(Promise promise, String what, DomainEvent event) {
        problems.add(new Problem(promise, what + ": " + event));
    }
}
