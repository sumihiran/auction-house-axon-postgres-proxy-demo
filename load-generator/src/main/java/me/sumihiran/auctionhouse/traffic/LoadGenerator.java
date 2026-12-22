package me.sumihiran.auctionhouse.traffic;

import java.nio.file.Path;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import me.sumihiran.auctionhouse.checker.Checker;
import me.sumihiran.auctionhouse.checker.CommandRecord;
import me.sumihiran.auctionhouse.checker.Problem;
import me.sumihiran.auctionhouse.client.AuctionHouseClient;
import me.sumihiran.auctionhouse.measure.Snapshot.Summary;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.store.EventLog;
import tools.jackson.databind.json.JsonMapper;

/**
 * Load generator that fills an empty store, sends the auction house the traffic of a run, and
 * checks the whole store afterwards.
 *
 * <p>The store has to be filled before the auction house starts. Its auctions were over long ago, so
 * the auction house would settle them while their bids are still being stored.
 */
public final class LoadGenerator {

    private static final int EVENTS_TOGETHER = 500;

    /**
     * The time set aside for opening the first auctions before the clock starts.
     */
    private static final Duration PREPARATION = Duration.ofSeconds(10);
    private static final Duration CATCH_UP_LIMIT = Duration.ofMinutes(10);

    /**
     * The time that settling an auction may take after it is over.
     */
    private static final Duration SETTLING_LIMIT = Duration.ofMinutes(1);

    private LoadGenerator() {}

    /**
     * Fill the store or run the load, and exit with status 1 if the store isn't right or a command
     * failed.
     *
     * @param args {@code fill} or {@code run}, and the host name and gRPC port of the server that
     * keeps the events; for a run, also the address of the auction house, the stages as
     * {@code rate:seconds} (500:60), seconds of warm-up before them (0), and a file for the results
     * in JSON (none)
     */
    public static void main(String[] args) {
        if (args.length == 2 && args[0].equals("fill")) {
            fill(args[1]);
            System.exit(0);
        }
        if (args.length < 3 || args.length > 6 || !args[0].equals("run")) {
            System.err.println("usage: fill <host:port>");
            System.err.println("       run <host:port> <http://host:port> [rate:seconds,...] [seconds of warm-up] [results.json]");
            System.exit(2);
        }
        var warmUp = Duration.ofSeconds(args.length > 4 ? Integer.parseInt(args[4]) : 0);
        var load = Load.parse(args.length > 3 ? args[3] : "500:60", warmUp);
        var file = args.length > 5 ? Path.of(args[5]) : null;
        boolean right = run(args[1], args[2], load, file);
        System.exit(right ? 0 : 1);
    }

    private static void fill(String server) {
        var history = new ArrayList<DomainEvent>();
        History.write(Profile.standard(), history::add);
        try (var log = new EventLog(server)) {
            if (log.read(event -> {}) > 0) {
                throw new IllegalStateException("the store has events already; every run needs an empty one");
            }
            timed("stored " + history.size() + " events", () -> {
                for (int i = 0; i < history.size(); i += EVENTS_TOGETHER) {
                    log.append(history.subList(i, Math.min(i + EVENTS_TOGETHER, history.size())));
                }
                return null;
            });
        }
    }

    /**
     * Check that a store holds the given events and nothing else.
     *
     * @param log the store to check
     * @param history the events it should hold, in order
     * @throws IllegalStateException if it holds others
     */
    static void requireOnly(EventLog log, List<DomainEvent> history) {
        var stored = new ArrayList<DomainEvent>();
        log.read(stored::add);
        if (!stored.equals(history)) {
            throw new IllegalStateException("the store holds " + stored.size() + " events, and not just the " + history.size()
                    + " it is filled with; fill an empty store before the auction house starts");
        }
    }

    private static boolean run(String server, String auctionHouse, Load load, Path file) {
        var clock = InstantSource.system();
        var profile = Profile.standard();
        var record = new CommandRecord();
        try (var log = new EventLog(server); var house = new AuctionHouseClient(auctionHouse, record)) {
            var history = new ArrayList<DomainEvent>();
            var checkerOfHistory = new Checker(0);
            var population = History.write(profile, event -> {
                history.add(event);
                checkerOfHistory.read(event);
            });
            requireOnly(log, history);
            var behind = timed("projections caught up", () -> problemsOfProjections(checkerOfHistory, house));
            if (!behind.isEmpty()) {
                return report(behind);
            }

            var plan = new Plan(profile, population, clock.instant().plus(PREPARATION), load);
            var results = timed("sent the traffic", () -> Traffic.run(house, plan, load, clock)).stream()
                    .filter(result -> result.stage().measured()).toList();
            results.forEach(LoadGenerator::print);
            if (file != null) {
                write(results, file);
            }

            // From then on, nothing changes the store.
            boolean settled = timed("settled the last auctions", () ->
                    comesTrue(() -> house.openAuctions().isEmpty(), profile.auctionLength().plus(SETTLING_LIMIT)));
            var checker = new Checker(history.size());
            timed("read the store", () -> log.read(checker::read));
            var problems = new ArrayList<>(checker.problems(record));
            problems.addAll(problemsOfProjections(checker, house));
            if (!settled) {
                System.out.println("  auctions that are over are still open");
            }
            return report(problems) && settled && results.stream().allMatch(result -> result.failures().isEmpty());
        }
    }

    /**
     * Give the projections time to catch up, and return what is still wrong then.
     */
    private static List<Problem> problemsOfProjections(Checker checker, AuctionHouseClient house) {
        var problems = new ArrayList<Problem>();
        comesTrue(() -> {
            problems.clear();
            problems.addAll(checker.problemsOfProjections(house.balances(), house.openAuctions()));
            return problems.isEmpty();
        }, CATCH_UP_LIMIT);
        return problems;
    }

    /**
     * Ask again and again until something is true, and return whether it became so in time.
     */
    private static boolean comesTrue(BooleanSupplier question, Duration limit) {
        long deadline = System.nanoTime() + limit.toNanos();
        while (!question.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        return true;
    }

    private static void print(Traffic.Result result) {
        System.out.printf("%n%d commands a second for %d s, times in ms:%n",
                result.stage().commandsPerSecond(), result.stage().length().toSeconds());
        System.out.printf("  %-34s %9s %8s %8s %8s %8s %8s%n", "", "count", "p50", "p90", "p99", "p99.9", "max");
        timesOf(result).forEach((name, s) -> System.out.printf("  %-34s %9d %8.2f %8.2f %8.2f %8.2f %8.1f%n",
                name, s.count(), s.p50(), s.p90(), s.p99(), s.p999(), s.max()));
        result.server().counts().forEach((name, s) -> System.out.printf("  %-34s %9d %8.0f %8.0f %8.0f %8.0f %8.0f%n",
                name, s.count(), s.p50(), s.p90(), s.p99(), s.p999(), s.max()));
        result.commands().forEach((kind, outcomes) -> System.out.printf("  %-20s %s%n", kind, outcomes));
        result.failures().forEach((cause, count) -> System.out.printf("  %d failed: %s%n", count, cause));
        System.out.printf("  %d conflicts, sent at most %d ms late%n", result.conflicts(), result.latest().toMillis());
    }

    private static void write(List<Traffic.Result> results, Path file) {
        var stages = results.stream().map(result -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("commandsPerSecond", result.stage().commandsPerSecond());
            out.put("from", result.from());
            out.put("to", result.from().plus(result.stage().length()));
            out.put("commands", result.commands());
            out.put("failures", result.failures());
            out.put("conflicts", result.conflicts());
            out.put("latestMs", result.latest().toMillis());
            out.put("timesMs", timesOf(result));
            out.put("counts", result.server().counts());
            return out;
        }).toList();
        JsonMapper.builder().build().writerWithDefaultPrettyPrinter().writeValue(file.toFile(), Map.of("stages", stages));
    }

    private static Map<String, Summary> timesOf(Traffic.Result result) {
        var times = new TreeMap<>(result.server().times());
        times.putAll(result.responses().times());
        return times;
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
