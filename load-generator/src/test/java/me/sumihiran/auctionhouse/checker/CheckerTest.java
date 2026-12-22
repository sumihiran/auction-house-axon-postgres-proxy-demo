package me.sumihiran.auctionhouse.checker;

import static me.sumihiran.auctionhouse.checker.Problem.Promise.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import me.sumihiran.auctionhouse.checker.Problem.Promise;
import me.sumihiran.auctionhouse.client.GivenUpException;
import me.sumihiran.auctionhouse.projections.Balances.Balance;
import me.sumihiran.auctionhouse.projections.OpenAuctions;
import me.sumihiran.auctionhouse.rules.Command;
import me.sumihiran.auctionhouse.rules.Command.*;
import me.sumihiran.auctionhouse.rules.Decision;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.rules.DomainEvent.*;
import me.sumihiran.auctionhouse.rules.Refusal;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link Checker} that damage a store in every way it has to notice.
 */
class CheckerTest {

    static final Instant CLOSING = Instant.parse("2026-12-20T12:00:00Z");
    static final UUID ALICE = id(1);
    static final UUID BOB = id(2);
    static final UUID SELLER = id(3);
    static final UUID VASE = id(11);
    static final UUID CLOCK = id(12);
    static final UUID SOLD = id(21);
    static final UUID UNSOLD = id(22);
    static final UUID OPEN = id(23);

    /**
     * A store with nothing wrong. Bob is outbid by Alice, who gets the vase. Nobody wants the
     * clock at first, then Bob bids.
     */
    static final List<DomainEvent> HEALTHY = List.of(
            new ParticipantRegistered(ALICE, "alice@example.com"), new MoneyDeposited(ALICE, 500),
            new ParticipantRegistered(BOB, "bob@example.com"), new MoneyDeposited(BOB, 300),
            new ParticipantRegistered(SELLER, "seller@example.com"), new MoneyDeposited(SELLER, 1),
            new EmailChanged(BOB, "bob@example.com", "robert@example.com"),
            new ItemRegistered(VASE, SELLER, "vase"), new ItemRegistered(CLOCK, SELLER, "clock"),
            new AuctionOpened(SOLD, VASE, SELLER, 100, CLOSING), new AuctionOpened(UNSOLD, CLOCK, SELLER, 100, CLOSING),
            new BidPlaced(SOLD, BOB, 150, null), new BidPlaced(SOLD, ALICE, 200, BOB),
            new AuctionSettled(SOLD, VASE, SELLER, ALICE, 200), new AuctionClosedUnsold(UNSOLD, CLOCK),
            new AuctionOpened(OPEN, CLOCK, SELLER, 50, CLOSING), new BidPlaced(OPEN, BOB, 60, null));

    @Test
    void finds_nothing_wrong_with_a_healthy_store() {
        assertEquals(Set.of(), broken(HEALTHY));
    }

    @Test
    void finds_money_spent_twice() {
        assertEquals(Set.of(MONEY_IS_SPENT_ONCE), broken(with(new BidPlaced(OPEN, ALICE, 301, BOB))));
        assertEquals(Set.of(), broken(with(new BidPlaced(OPEN, ALICE, 300, BOB))));
    }

    @Test
    void finds_an_item_in_two_places() {
        assertEquals(Set.of(AN_ITEM_IS_IN_ONE_PLACE), broken(with(new AuctionOpened(id(30), CLOCK, SELLER, 1, CLOSING))));
        assertEquals(Set.of(AN_ITEM_IS_IN_ONE_PLACE), broken(with(new AuctionOpened(id(30), VASE, SELLER, 1, CLOSING))));
        assertEquals(Set.of(AN_ITEM_IS_IN_ONE_PLACE), broken(with(new ItemRegistered(VASE, BOB, "vase"))));
        assertEquals(Set.of(AN_ITEM_IS_IN_ONE_PLACE), broken(with(new ItemRegistered(id(31), SELLER, "lamp"),
                new AuctionOpened(id(30), id(31), SELLER, 1, CLOSING), new AuctionClosedUnsold(id(30), VASE))));
    }

    @Test
    void finds_a_bid_that_should_not_lead() {
        assertEquals(Set.of(THE_HIGHEST_BID_WINS), broken(with(new BidPlaced(OPEN, ALICE, 60, BOB))), "not higher");
        assertEquals(Set.of(THE_HIGHEST_BID_WINS), broken(with(new BidPlaced(OPEN, ALICE, 61, null))), "overtakes nobody");
        assertEquals(Set.of(THE_HIGHEST_BID_WINS), broken(with(new BidPlaced(OPEN, BOB, 61, BOB))), "leads already");
        assertEquals(Set.of(THE_HIGHEST_BID_WINS), broken(with(new BidPlaced(SOLD, BOB, 201, ALICE))), "closed");
        assertEquals(Set.of(THE_HIGHEST_BID_WINS),
                broken(replaced(new BidPlaced(OPEN, BOB, 60, null), new BidPlaced(OPEN, BOB, 49, null))), "below the minimum");
        assertEquals(Set.of(THE_HIGHEST_BID_WINS),
                broken(replaced(new BidPlaced(OPEN, BOB, 60, null), new BidPlaced(OPEN, BOB, 60, ALICE))), "the first");
        assertEquals(Set.of(THE_HIGHEST_BID_WINS),
                broken(replaced(new BidPlaced(OPEN, BOB, 60, null), new BidPlaced(OPEN, SELLER, 60, null))), "the seller's own");
    }

    @Test
    void finds_an_auction_that_is_not_closed_as_it_should_be() {
        assertEquals(Set.of(THE_HIGHEST_BID_WINS), broken(with(new AuctionSettled(SOLD, VASE, SELLER, ALICE, 200))), "twice");
        assertEquals(Set.of(THE_HIGHEST_BID_WINS), broken(with(new AuctionClosedUnsold(UNSOLD, CLOCK))), "unsold twice");
        assertEquals(Set.of(THE_HIGHEST_BID_WINS), broken(with(new AuctionSettled(OPEN, CLOCK, SELLER, BOB, 59))), "wrong price");
        assertEquals(Set.of(THE_HIGHEST_BID_WINS), broken(with(new AuctionSettled(OPEN, CLOCK, SELLER, ALICE, 60))), "wrong winner");
        assertEquals(Set.of(THE_HIGHEST_BID_WINS), broken(with(new AuctionClosedUnsold(OPEN, CLOCK))), "somebody had bid");
        assertEquals(Set.of(THE_HIGHEST_BID_WINS, AN_ITEM_IS_IN_ONE_PLACE),
                broken(with(new AuctionOpened(OPEN, CLOCK, SELLER, 50, CLOSING))), "opened twice");
    }

    @Test
    void finds_an_address_with_two_holders() {
        assertEquals(Set.of(AN_ADDRESS_HAS_ONE_HOLDER), broken(with(new ParticipantRegistered(id(4), "alice@example.com"))));
        assertEquals(Set.of(AN_ADDRESS_HAS_ONE_HOLDER), broken(with(new ParticipantRegistered(ALICE, "a@example.com"))));
        assertEquals(Set.of(AN_ADDRESS_HAS_ONE_HOLDER),
                broken(with(new EmailChanged(BOB, "robert@example.com", "alice@example.com"))));
        assertEquals(Set.of(AN_ADDRESS_HAS_ONE_HOLDER),
                broken(with(new EmailChanged(BOB, "bob@example.com", "bobby@example.com"))), "an address given up before");
        assertEquals(Set.of(), broken(with(new ParticipantRegistered(id(4), "bob@example.com"))), "free again");
    }

    @Test
    void finds_events_about_something_unknown() {
        for (DomainEvent event : List.of(
                new MoneyDeposited(id(99), 1), new EmailChanged(id(99), "x@example.com", "y@example.com"),
                new ItemRegistered(id(98), id(99), "ghost"), new AuctionOpened(id(97), id(99), SELLER, 1, CLOSING),
                new BidPlaced(id(99), BOB, 1, null), new AuctionSettled(id(99), CLOCK, SELLER, BOB, 1),
                new AuctionClosedUnsold(id(99), CLOCK))) {
            assertEquals(true, broken(with(event)).contains(NOTHING_IS_UNKNOWN), () -> "not noticed: " + event);
        }
    }

    @Test
    void finds_accepted_commands_that_are_not_stored_once() {
        var record = recordOf(HEALTHY);
        assertEquals(Set.of(), compared(HEALTHY, record));
        for (int i = 0; i < HEALTHY.size(); i++) {
            var lost = new ArrayList<>(HEALTHY);
            lost.remove(i);
            assertEquals(true, compared(lost, record).contains(COMMANDS_ARE_STORED_ONCE), "not noticed: lost event " + i);
        }
        assertEquals(Set.of(COMMANDS_ARE_STORED_ONCE), compared(with(new MoneyDeposited(BOB, 300)), record), "twice");
    }

    @Test
    void finds_events_no_accepted_command_stored() {
        var deposit = new DepositMoney(BOB, 5);
        var stored = with(new MoneyDeposited(BOB, 5));

        assertEquals(Set.of(COMMANDS_ARE_STORED_ONCE), compared(stored, recordOf(HEALTHY)));
        var refused = recordOf(HEALTHY);
        refused.ended(deposit, Decision.refuse(Refusal.UNKNOWN_PARTICIPANT), null);
        assertEquals(Set.of(COMMANDS_ARE_STORED_ONCE), compared(stored, refused));
        var givenUp = recordOf(HEALTHY);
        givenUp.ended(deposit, null, new GivenUpException("conflict"));
        assertEquals(Set.of(COMMANDS_ARE_STORED_ONCE), compared(stored, givenUp));
    }

    @Test
    void expects_the_auction_house_to_settle_each_auction_once() {
        var settled = new AuctionSettled(OPEN, CLOCK, SELLER, BOB, 60);

        assertEquals(Set.of(), compared(with(settled), recordOf(HEALTHY)), "nobody sent a command for it");
        assertEquals(Set.of(THE_HIGHEST_BID_WINS), compared(with(settled, settled), recordOf(HEALTHY)), "twice");
    }

    @Test
    void a_failed_command_is_stored_once_or_not_at_all() {
        UUID dave = id(4);
        Map<Command, List<DomainEvent>> outcomes = Map.of(
                new RegisterParticipant(dave, "dave@example.com", 5),
                List.of(new ParticipantRegistered(dave, "dave@example.com"), new MoneyDeposited(dave, 5)),
                new ChangeEmail(BOB, "b@example.com"), List.of(new EmailChanged(BOB, "robert@example.com", "b@example.com")),
                new DepositMoney(BOB, 5), List.of(new MoneyDeposited(BOB, 5)),
                new RegisterItem(id(31), BOB, "lamp"), List.of(new ItemRegistered(id(31), BOB, "lamp")),
                new Command.OpenAuction(id(32), VASE, ALICE, 5, CLOSING),
                List.of(new AuctionOpened(id(32), VASE, ALICE, 5, CLOSING)),
                new PlaceBid(OPEN, ALICE, 70), List.of(new BidPlaced(OPEN, ALICE, 70, BOB)));
        outcomes.forEach((command, events) -> {
            var record = recordOf(HEALTHY);
            record.ended(command, null, new IllegalStateException("connection lost"));

            assertEquals(Set.of(), compared(HEALTHY, record), () -> "not stored: " + command);
            var stored = with(events.toArray(DomainEvent[]::new));
            assertEquals(Set.of(), compared(stored, record), () -> "stored: " + command);
            stored.addAll(events);
            assertEquals(true, compared(stored, record).contains(COMMANDS_ARE_STORED_ONCE), () -> "stored twice: " + command);
        });

        var half = recordOf(HEALTHY);
        half.ended(new RegisterParticipant(dave, "dave@example.com", 5), null, new IllegalStateException("connection lost"));
        assertEquals(Set.of(COMMANDS_ARE_STORED_ONCE),
                compared(with(new ParticipantRegistered(dave, "dave@example.com")), half));
    }

    @Test
    void compares_only_what_was_stored_during_the_run() {
        var checker = new Checker(HEALTHY.size());
        with(new MoneyDeposited(BOB, 5)).forEach(checker::read);

        assertEquals(Set.of(), promises(checker.problems(recordOf(List.of(new MoneyDeposited(BOB, 5))))));
        assertEquals(Set.of(COMMANDS_ARE_STORED_ONCE), promises(checker.problems(recordOf(List.of()))));
    }

    @Test
    void finds_projections_that_are_wrong() {
        var balances = Map.of(ALICE, new Balance(300, 0), BOB, new Balance(240, 60), SELLER, new Balance(201, 0));
        var open = Map.of(OPEN, new OpenAuctions.OpenAuction(OPEN, CLOSING, 50, 60, BOB));
        var checker = new Checker(0);
        HEALTHY.forEach(checker::read);

        assertEquals(Set.of(), promises(checker.problemsOfProjections(balances, open)));
        assertEquals(Set.of(PROJECTIONS_ARE_RIGHT),
                promises(checker.problemsOfProjections(changed(balances, BOB, new Balance(300, 0)), open)), "a balance");
        assertEquals(Set.of(PROJECTIONS_ARE_RIGHT),
                promises(checker.problemsOfProjections(changed(balances, id(99), new Balance(1, 0)), open)), "somebody unknown");
        assertEquals(Set.of(PROJECTIONS_ARE_RIGHT), promises(checker.problemsOfProjections(Map.of(), open)), "no balances");
        assertEquals(Set.of(PROJECTIONS_ARE_RIGHT), promises(checker.problemsOfProjections(balances, Map.of())), "an auction missing");
        assertEquals(Set.of(PROJECTIONS_ARE_RIGHT), promises(checker.problemsOfProjections(balances,
                changed(open, SOLD, new OpenAuctions.OpenAuction(SOLD, CLOSING, 100, 200, ALICE)))), "an auction still open");
    }

    /**
     * Return the promises that a store breaks, if every event in it comes from an accepted
     * command.
     */
    private static Set<Promise> broken(List<DomainEvent> stored) {
        return compared(stored, recordOf(stored));
    }

    private static Set<Promise> compared(List<DomainEvent> stored, CommandRecord record) {
        var checker = new Checker(0);
        stored.forEach(checker::read);
        return promises(checker.problems(record));
    }

    private static Set<Promise> promises(List<Problem> problems) {
        return problems.stream().map(Problem::promise).collect(Collectors.toSet());
    }

    private static CommandRecord recordOf(List<DomainEvent> events) {
        var record = new CommandRecord();
        // Which command it was makes no difference once it is accepted.
        events.forEach(event -> record.ended(new SettleAuction(SOLD), Decision.accept(event), null));
        return record;
    }

    private static List<DomainEvent> with(DomainEvent... more) {
        var events = new ArrayList<>(HEALTHY);
        events.addAll(List.of(more));
        return events;
    }

    private static List<DomainEvent> replaced(DomainEvent event, DomainEvent by) {
        return HEALTHY.stream().map(e -> e.equals(event) ? by : e).toList();
    }

    private static <T> Map<UUID, T> changed(Map<UUID, T> map, UUID key, T value) {
        var changed = new HashMap<>(map);
        changed.put(key, value);
        return changed;
    }

    private static UUID id(long number) {
        return new UUID(0, number);
    }
}
