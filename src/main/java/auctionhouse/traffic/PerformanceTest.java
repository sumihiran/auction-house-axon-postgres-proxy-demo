package auctionhouse.traffic;

import auctionhouse.AuctionCloser;
import auctionhouse.AuctionHouse;
import auctionhouse.checker.Checker;
import auctionhouse.checker.Problem;
import auctionhouse.measure.Timings;
import auctionhouse.rules.DomainEvent;
import auctionhouse.server.EventLog;
import java.nio.file.Path;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import tools.jackson.databind.json.JsonMapper;

/** Fills an empty server, sends it the traffic of a run, and checks the whole store afterwards. */
public final class PerformanceTest {

    private static final int EVENTS_TOGETHER = 500;
    /** For opening the first auctions before the clock starts. */
    private static final Duration PREPARATION = Duration.ofSeconds(10);
    private static final Duration CATCH_UP_LIMIT = Duration.ofMinutes(10);

    private PerformanceTest() {}

    /**
     * Runs the test, and ends with status 1 if the store isn't right or a command failed.
     *
     * @param args the server's host name and gRPC port, commands per second (500), seconds measured
     *     (600), seconds of warm-up before them (0), and a file for the timings in JSON (none)
     */
    public static void main(String[] args) {
        if (args.length == 0 || args.length > 5) {
            System.err.println("usage: <host:port> [commands per second] [seconds] [seconds of warm-up] [timings.json]");
            System.exit(2);
        }
        var profile = Profile.standard(args.length > 1 ? Integer.parseInt(args[1]) : 500);
        var length = Duration.ofSeconds(args.length > 2 ? Integer.parseInt(args[2]) : 600);
        var warmUp = Duration.ofSeconds(args.length > 3 ? Integer.parseInt(args[3]) : 0);
        var timingsFile = args.length > 4 ? Path.of(args[4]) : null;
        boolean right = run(args[0], profile, warmUp, length, timingsFile);
        System.exit(right ? 0 : 1);
    }

    private static boolean run(String address, Profile profile, Duration warmUp, Duration length, Path timingsFile) {
        var clock = InstantSource.system();
        try (var log = new EventLog(address)) {
            var history = new ArrayList<DomainEvent>();
            var checkerOfHistory = new Checker(0);
            var population = History.write(profile, event -> {
                history.add(event);
                checkerOfHistory.read(event);
            });
            if (log.read(event -> {}) > 0) {
                throw new IllegalStateException("the server has events already; every run needs a fresh one");
            }
            timed("stored " + history.size() + " events", () -> {
                for (int i = 0; i < history.size(); i += EVENTS_TOGETHER) {
                    log.append(history.subList(i, Math.min(i + EVENTS_TOGETHER, history.size())));
                }
                return null;
            });

            var timings = new Timings();
            try (var house = new AuctionHouse(address, clock, timings, Duration.ZERO)) {
                var behind = timed("projections caught up", () -> problemsOfProjections(checkerOfHistory, house));
                if (!behind.isEmpty()) {
                    return report(behind);
                }
                Traffic.Result result;
                try (var _ = new AuctionCloser(house, clock)) {
                    var plan = new Plan(profile, population, clock.instant().plus(PREPARATION));
                    result = timed("sent the traffic", () -> Traffic.run(house, plan, warmUp, length, clock));
                }
                report(timings, profile, warmUp, length, timingsFile);
                result.commands().forEach((kind, outcomes) -> System.out.printf("  %-20s %s%n", kind, outcomes));
                result.failures().forEach((cause, count) -> System.out.printf("  %d failed: %s%n", count, cause));
                System.out.printf("  %d conflicts, sent at most %d ms late%n", house.conflicts(), result.latest().toMillis());

                var checker = new Checker(history.size());
                timed("read the store", () -> log.read(checker::read));
                var problems = new ArrayList<>(checker.problems(house.record()));
                problems.addAll(problemsOfProjections(checker, house));
                return report(problems) && result.failures().isEmpty();
            }
        }
    }

    /** Gives the projections time to catch up, and returns what is still wrong then. */
    private static List<Problem> problemsOfProjections(Checker checker, AuctionHouse house) {
        long deadline = System.nanoTime() + CATCH_UP_LIMIT.toNanos();
        while (true) {
            var problems = checker.problemsOfProjections(house.balances().all(), house.openAuctions().all());
            if (problems.isEmpty() || System.nanoTime() > deadline) {
                return problems;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** Prints the timings of the measured part, and writes them to a file if one is given. */
    private static void report(Timings timings, Profile profile, Duration warmUp, Duration length, Path file) {
        System.out.println("timings in ms, after a warm-up of " + warmUp.toSeconds() + " s:");
        System.out.printf("  %-34s %9s %8s %8s %8s %8s %8s%n", "", "count", "p50", "p90", "p99", "p99.9", "max");
        timings.times().forEach((name, s) -> System.out.printf("  %-34s %9d %8.2f %8.2f %8.2f %8.2f %8.1f%n",
                name, s.count(), s.p50(), s.p90(), s.p99(), s.p999(), s.max()));
        timings.counts().forEach((name, s) -> System.out.printf("  %-34s %9d %8.0f %8.0f %8.0f %8.0f %8.0f%n",
                name, s.count(), s.p50(), s.p90(), s.p99(), s.p999(), s.max()));
        if (file == null) {
            return;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("commandsPerSecond", profile.commandsPerSecond());
        out.put("warmUpSeconds", warmUp.toSeconds());
        out.put("measuredSeconds", length.toSeconds());
        out.put("timesMs", timings.times());
        out.put("counts", timings.counts());
        JsonMapper.builder().build().writerWithDefaultPrettyPrinter().writeValue(file.toFile(), out);
    }

    private static boolean report(List<Problem> problems) {
        problems.stream().limit(20).forEach(problem -> System.out.println("  " + problem));
        System.out.println(problems.isEmpty() ? "the store is right" : problems.size() + " problems");
        return problems.isEmpty();
    }

    private static <T> T timed(String what, Supplier<T> task) {
        long start = System.nanoTime();
        T result = task.get();
        System.out.printf("%s in %.1f s%n", what, (System.nanoTime() - start) / 1e9);
        return result;
    }
}
