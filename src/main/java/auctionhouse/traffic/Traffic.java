package auctionhouse.traffic;

import auctionhouse.AuctionHouse;
import auctionhouse.projections.OpenAuctions.OpenAuction;
import auctionhouse.rules.Command;
import auctionhouse.rules.Command.PlaceBid;
import auctionhouse.rules.Decision.Accepted;
import auctionhouse.rules.Decision.Refused;
import auctionhouse.traffic.Step.Bid;
import auctionhouse.traffic.Step.Send;
import java.time.Duration;
import java.time.InstantSource;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.axonframework.eventsourcing.eventstore.AppendEventsTransactionRejectedException;

/** Sends the commands of a plan when they are due, however long the ones before them take. */
final class Traffic {

    private static final int OPENED_TOGETHER = 50;

    private final AuctionHouse house;
    private final Map<String, Map<String, Long>> outcomes = new TreeMap<>();
    private final Map<String, Long> failures = new TreeMap<>();

    private Traffic(AuctionHouse house) {
        this.house = house;
    }

    /**
     * How a run went.
     *
     * @param commands how many commands of each kind ended in which way
     * @param failures why commands failed, and how many for each cause
     * @param latest   the longest a command was sent after it was due; if this is more than a moment,
     *                 the machine couldn't keep up
     */
    record Result(Map<String, Map<String, Long>> commands, Map<String, Long> failures, Duration latest) {}

    /** Follows a plan for some time, and waits until every command has ended. */
    static Result run(AuctionHouse house, Plan plan, Duration length, InstantSource clock) {
        return new Traffic(house).run(plan, length, clock);
    }

    private Result run(Plan plan, Duration length, InstantSource clock) {
        long start = System.nanoTime() + Duration.between(clock.instant(), plan.start()).toNanos();
        openAuctions(plan);
        long latest = 0;
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Step step = plan.next(); step.due().compareTo(length) < 0; step = plan.next()) {
                long due = start + step.due().toNanos();
                waitUntil(due);
                latest = Math.max(latest, System.nanoTime() - due);
                Step now = step;
                threads.execute(() -> send(commandOf(now)));
            }
        }
        return new Result(outcomes, failures, Duration.ofNanos(latest));
    }

    private void openAuctions(Plan plan) {
        var together = new Semaphore(OPENED_TOGETHER);
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Command auction : plan.openAtStart()) {
                together.acquireUninterruptibly();
                threads.execute(() -> {
                    send(auction);
                    together.release();
                });
            }
        }
    }

    private Command commandOf(Step step) {
        return switch (step) {
            case Send send -> send.command();
            case Bid bid -> new PlaceBid(bid.auction(), bid.bidder(), house.openAuctions().find(bid.auction())
                    .filter(auction -> auction.leader() != null)
                    .map(OpenAuction::leadingBid)
                    .map(leading -> leading + bid.raise())
                    .orElse(bid.minimumPrice()));
        };
    }

    private void send(Command command) {
        String outcome;
        try {
            outcome = switch (house.send(command).orTimeout(1, TimeUnit.MINUTES).join()) {
                case Accepted _ -> "accepted";
                case Refused(var reason) -> reason.name();
            };
        } catch (CompletionException e) {
            outcome = e.getCause() instanceof AppendEventsTransactionRejectedException ? "given up" : "failed";
            if (outcome.equals("failed")) {
                synchronized (outcomes) {
                    failures.merge(rootOf(e).toString(), 1L, Long::sum);
                }
            }
        }
        synchronized (outcomes) {
            outcomes.computeIfAbsent(command.getClass().getSimpleName(), kind -> new TreeMap<>()).merge(outcome, 1L, Long::sum);
        }
    }

    private static Throwable rootOf(Throwable failure) {
        return failure.getCause() == null ? failure : rootOf(failure.getCause());
    }

    private static void waitUntil(long time) {
        for (long left = time - System.nanoTime(); left > 0; left = time - System.nanoTime()) {
            LockSupport.parkNanos(left);
        }
    }
}
