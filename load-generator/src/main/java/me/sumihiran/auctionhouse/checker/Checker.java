package me.sumihiran.auctionhouse.checker;

import static me.sumihiran.auctionhouse.checker.Problem.Promise.COMMANDS_ARE_STORED_ONCE;
import static me.sumihiran.auctionhouse.checker.Problem.Promise.PROJECTIONS_ARE_RIGHT;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import me.sumihiran.auctionhouse.projections.Balances.Balance;
import me.sumihiran.auctionhouse.projections.OpenAuctions.OpenAuction;
import me.sumihiran.auctionhouse.rules.Command;
import me.sumihiran.auctionhouse.rules.Command.*;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.rules.DomainEvent.*;

/**
 * Checks a whole store after a run.
 *
 * <p>Verifies that the events make sense in their order, and that they are what the application's
 * commands stored. All events have to be {@linkplain #read read} first.
 */
public final class Checker {

    private static final Balance NO_MONEY = new Balance(0, 0);

    private final long eventsBefore;
    private final Books books = new Books();

    /**
     * The events of the run, and how often each is stored.
     */
    private final Map<DomainEvent, Integer> stored = new HashMap<>();
    private long read;

    /**
     * Create a new {@code Checker} that has read nothing.
     *
     * @param eventsBefore the number of events stored before the run, which aren't compared with
     * its commands
     */
    public Checker(long eventsBefore) {
        this.eventsBefore = eventsBefore;
    }

    /**
     * Take the next event of the store.
     *
     * <p>All events have to be read, in order, before looking for problems.
     *
     * @param event the next event
     */
    public void read(DomainEvent event) {
        books.enter(event);
        if (read++ >= eventsBefore) {
            stored.merge(event, 1, Integer::sum);
        }
    }

    /**
     * Return what is wrong with the store, once all commands have ended.
     *
     * @param record how the commands of the run ended
     * @return the problems found; empty if the store is right
     */
    public List<Problem> problems(CommandRecord record) {
        var problems = new ArrayList<>(books.problems());
        var unexplained = new HashMap<>(stored);
        record.accepted().forEach((event, times) -> {
            int found = unexplained.getOrDefault(event, 0);
            if (found < times) {
                problems.add(new Problem(COMMANDS_ARE_STORED_ONCE,
                        "accepted " + times + " times, stored " + found + " times: " + event));
            }
            take(unexplained, event, times);
        });
        explainByFailures(record, unexplained, problems);
        // The auction house settles auctions itself. The books show if it does so wrongly or twice.
        unexplained.keySet().removeIf(event -> event instanceof AuctionSettled || event instanceof AuctionClosedUnsold);
        unexplained.forEach((event, times) -> problems.add(new Problem(COMMANDS_ARE_STORED_ONCE,
                "stored " + times + " times more than accepted: " + event)));
        return problems;
    }

    /**
     * Account for the events of failed commands, each of which may have stored all of its events
     * or none.
     */
    private static void explainByFailures(
            CommandRecord record, Map<DomainEvent, Integer> unexplained, List<Problem> problems) {
        if (record.failed().isEmpty()) {
            return;
        }
        var byTrace = new HashMap<Object, List<DomainEvent>>();
        unexplained.forEach((event, times) -> {
            for (int i = 0; i < times; i++) {
                byTrace.computeIfAbsent(traceOf(event), trace -> new ArrayList<>()).add(event);
            }
        });
        for (Command command : record.failed()) {
            var traces = tracesOf(command);
            var found = traces.stream().filter(trace -> !byTrace.getOrDefault(trace, List.of()).isEmpty()).toList();
            if (!found.isEmpty() && found.size() < traces.size()) {
                problems.add(new Problem(COMMANDS_ARE_STORED_ONCE, "stored in part: " + command));
            }
            found.forEach(trace -> take(unexplained, byTrace.get(trace).removeLast(), 1));
        }
    }

    private static void take(Map<DomainEvent, Integer> events, DomainEvent event, int times) {
        events.computeIfPresent(event, (e, left) -> left > times ? left - times : null);
    }

    /**
     * Return what the given command is known to leave in the store, with one trace for each event.
     */
    private static List<Object> tracesOf(Command command) {
        return switch (command) {
            case RegisterParticipant c -> List.of(
                    traceOf(new ParticipantRegistered(c.participant(), c.email())),
                    traceOf(new MoneyDeposited(c.participant(), c.openingDeposit())));
            case ChangeEmail c -> List.of(traceOf(new EmailChanged(c.participant(), null, c.newEmail())));
            case DepositMoney c -> List.of(traceOf(new MoneyDeposited(c.participant(), c.amount())));
            case RegisterItem c -> List.of(traceOf(new ItemRegistered(c.item(), c.owner(), c.name())));
            case Command.OpenAuction c -> List.of(traceOf(
                    new AuctionOpened(c.auction(), c.item(), c.seller(), c.minimumPrice(), c.closesAt())));
            case PlaceBid c -> List.of(traceOf(new BidPlaced(c.auction(), c.bidder(), c.amount(), null)));
            case SettleAuction c -> List.of(traceOf(new AuctionClosedUnsold(c.auction(), null)));
        };
    }

    /**
     * Return the given event without the parts that only the decision could tell.
     */
    private static Object traceOf(DomainEvent event) {
        return switch (event) {
            case EmailChanged e -> new EmailChanged(e.participant(), null, e.newEmail());
            case BidPlaced e -> new BidPlaced(e.auction(), e.bidder(), e.amount(), null);
            case AuctionSettled e -> new AuctionClosedUnsold(e.auction(), null);
            case AuctionClosedUnsold e -> new AuctionClosedUnsold(e.auction(), null);
            case ParticipantRegistered e -> e;
            case MoneyDeposited e -> e;
            case ItemRegistered e -> e;
            case AuctionOpened e -> e;
        };
    }

    /**
     * Return where the projections differ from the store.
     *
     * <p>Projections need time to catch up, so a difference counts only if it persists.
     *
     * @param balances the balances as projected
     * @param openAuctions the open auctions as projected
     * @return the differences found; empty if the projections are right
     */
    public List<Problem> problemsOfProjections(Map<UUID, Balance> balances, Map<UUID, OpenAuction> openAuctions) {
        var problems = new ArrayList<Problem>();
        compare("balance", books.balances(), balances, NO_MONEY, problems);
        compare("open auction", books.openAuctions(), openAuctions, null, problems);
        return problems;
    }

    private static <T> void compare(
            String what, Map<UUID, T> expected, Map<UUID, T> shown, T ifMissing, List<Problem> problems) {
        var all = new HashSet<>(expected.keySet());
        all.addAll(shown.keySet());
        for (UUID id : all) {
            T right = expected.getOrDefault(id, ifMissing);
            T actual = shown.getOrDefault(id, ifMissing);
            if (!Objects.equals(right, actual)) {
                problems.add(new Problem(PROJECTIONS_ARE_RIGHT, what + " of " + id + " is " + right + ", shown as " + actual));
            }
        }
    }
}
