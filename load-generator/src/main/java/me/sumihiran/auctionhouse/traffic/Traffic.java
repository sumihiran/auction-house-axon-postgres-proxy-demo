package me.sumihiran.auctionhouse.traffic;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.LockSupport;
import me.sumihiran.auctionhouse.client.AuctionHouseClient;
import me.sumihiran.auctionhouse.client.GivenUpException;
import me.sumihiran.auctionhouse.http.ServerTimings;
import me.sumihiran.auctionhouse.measure.Snapshot;
import me.sumihiran.auctionhouse.measure.Timings;
import me.sumihiran.auctionhouse.projections.OpenAuctions.OpenAuction;
import me.sumihiran.auctionhouse.rules.Command;
import me.sumihiran.auctionhouse.rules.Command.PlaceBid;
import me.sumihiran.auctionhouse.rules.Decision.Accepted;
import me.sumihiran.auctionhouse.rules.Decision.Refused;
import me.sumihiran.auctionhouse.traffic.Load.Stage;
import me.sumihiran.auctionhouse.traffic.Step.Bid;
import me.sumihiran.auctionhouse.traffic.Step.Send;

/**
 * Sends the commands of a {@link Plan} when they are due, however long the ones before them take.
 */
final class Traffic {

    private static final int OPENED_TOGETHER = 50;

    /**
     * How many commands may be on their way. Beyond that, a server that can't keep up would get
     * ever more of them, until they all take too long.
     */
    static final int MOST_ON_THEIR_WAY = 2_000;

    private final AuctionHouseClient house;
    private final Semaphore room = new Semaphore(MOST_ON_THEIR_WAY);

    private Traffic(AuctionHouseClient house) {
        this.house = house;
    }

    /**
     * Result of a stage, for the commands that were due in it.
     *
     * @param stage the rate and length of the stage
     * @param from when the stage started
     * @param commands how many commands of each kind ended in which way; {@code not sent} if
     * {@value #MOST_ON_THEIR_WAY} others were on their way
     * @param failures why commands failed, and how many for each cause
     * @param latest the longest a command was sent after it was due; if this is more than a
     * moment, the machine couldn't keep up
     * @param conflicts the attempts at commands that met a conflict during the stage
     * @param server what the auction house timed during the stage
     * @param responses the times from when a command was due to its outcome
     */
    record Result(
            Stage stage, Instant from, Map<String, Map<String, Long>> commands, Map<String, Long> failures,
            Duration latest, long conflicts, Snapshot server, Snapshot responses) {}

    /**
     * Follow the given plan, and wait until every command has ended.
     *
     * @param house the auction house to send the commands to
     * @param plan the commands and when they are due
     * @param load the load that the plan was made for
     * @param clock the clock that the start of the plan refers to
     * @return the result of each stage
     */
    static List<Result> run(AuctionHouseClient house, Plan plan, Load load, InstantSource clock) {
        return new Traffic(house).run(plan, load, clock);
    }

    private List<Result> run(Plan plan, Load load, InstantSource clock) {
        long start = System.nanoTime() + Duration.between(clock.instant(), plan.start()).toNanos();
        openAuctions(plan);
        var tallies = new ArrayList<Tally>();
        // What the auction house had timed at the start of every stage, and at the end.
        var timings = new ArrayList<CompletableFuture<ServerTimings>>();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Step step = plan.next(); step.due().compareTo(load.length()) < 0; step = plan.next()) {
                long due = start + step.due().toNanos();
                waitUntil(due);
                while (step.due().compareTo(load.startOf(tallies.size())) >= 0) {
                    tallies.add(new Tally());
                    timings.add(house.timings());
                }
                Tally tally = tallies.getLast();
                tally.latest = Math.max(tally.latest, System.nanoTime() - due);
                Step now = step;
                if (room.tryAcquire()) {
                    threads.execute(() -> {
                        try {
                            send(now, due, tally);
                        } finally {
                            room.release();
                        }
                    });
                } else {
                    tally.ended(kindOf(now), "not sent");
                }
            }
        }
        timings.add(house.timings());
        var results = new ArrayList<Result>();
        for (int i = 0; i < tallies.size(); i++) {
            var tally = tallies.get(i);
            var before = known(timings.get(i));
            var after = known(timings.get(i + 1));
            results.add(new Result(load.stages().get(i), plan.start().plus(load.startOf(i)), tally.outcomes, tally.failures,
                    Duration.ofNanos(tally.latest), after.conflicts() - before.conflicts(),
                    after.timings().decoded().minus(before.timings().decoded()), tally.responses.snapshot()));
        }
        return results;
    }

    /**
     * Return the timings, or none if the auction house couldn't tell them.
     */
    private static ServerTimings known(CompletableFuture<ServerTimings> timings) {
        return timings.exceptionally(failure -> new ServerTimings(0, new Timings().snapshot().encoded())).join();
    }

    private void openAuctions(Plan plan) {
        var together = new Semaphore(OPENED_TOGETHER);
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Command auction : plan.openAtStart()) {
                together.acquireUninterruptibly();
                threads.execute(() -> {
                    // Bids on one that failed are refused.
                    house.send(auction).exceptionally(failure -> null).join();
                    together.release();
                });
            }
        }
    }

    private Command commandOf(Step step) {
        return switch (step) {
            case Send send -> send.command();
            case Bid bid -> new PlaceBid(bid.auction(), bid.bidder(), house.findAuction(bid.auction()).join()
                    .filter(auction -> auction.leader() != null)
                    .map(OpenAuction::leadingBid)
                    .map(leading -> leading + bid.raise())
                    .orElse(bid.minimumPrice()));
        };
    }

    private static String kindOf(Step step) {
        return switch (step) {
            case Send send -> send.command().getClass().getSimpleName();
            case Bid _ -> PlaceBid.class.getSimpleName();
        };
    }

    /**
     * Send the command of a step and keep how it ended.
     *
     * @param step what to send
     * @param due when it was due, which its response time is counted from
     * @param tally the tally of the stage it was due in
     */
    private void send(Step step, long due, Tally tally) {
        String outcome;
        try {
            outcome = switch (house.send(commandOf(step)).join()) {
                case Accepted _ -> "accepted";
                case Refused(var reason) -> reason.name();
            };
        } catch (CompletionException e) {
            outcome = e.getCause() instanceof GivenUpException ? "given up" : "failed";
            if (outcome.equals("failed")) {
                tally.failed(rootOf(e));
            }
        }
        tally.responses.time("response " + kindOf(step), System.nanoTime() - due);
        tally.ended(kindOf(step), outcome);
    }

    private static Throwable rootOf(Throwable failure) {
        return failure.getCause() == null ? failure : rootOf(failure.getCause());
    }

    private static void waitUntil(long time) {
        for (long left = time - System.nanoTime(); left > 0; left = time - System.nanoTime()) {
            LockSupport.parkNanos(left);
        }
    }

    /**
     * How the commands of one stage ended.
     */
    private static final class Tally {
        private final Map<String, Map<String, Long>> outcomes = new TreeMap<>();
        private final Map<String, Long> failures = new TreeMap<>();
        private final Timings responses = new Timings();
        private long latest;

        synchronized void ended(String kind, String outcome) {
            outcomes.computeIfAbsent(kind, _ -> new TreeMap<>()).merge(outcome, 1L, Long::sum);
        }

        synchronized void failed(Throwable cause) {
            failures.merge(cause.toString(), 1L, Long::sum);
        }
    }
}
