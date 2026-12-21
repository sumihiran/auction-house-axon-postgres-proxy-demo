package auctionhouse.traffic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import auctionhouse.AuctionCloser;
import auctionhouse.AuctionHouse;
import auctionhouse.TestServer;
import auctionhouse.checker.Checker;
import auctionhouse.rules.DomainEvent;
import auctionhouse.server.EventLog;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;

class TrafficTest {

    /** Earlier than any closing time in the other tests, whose auctions may be on the same server. */
    private static final Instant EVENING = Instant.parse("2026-12-18T20:00:00Z");

    private final long started = System.nanoTime();
    private final InstantSource clock = () -> EVENING.plusNanos(System.nanoTime() - started);

    @Test
    void follows_the_plan_and_leaves_a_store_that_is_right() {
        var profile = new Profile(started, 100, 400, 50, 5, 20, Duration.ofSeconds(2), 200, 200_000);
        var length = Duration.ofSeconds(5);
        try (var log = new EventLog(TestServer.address())) {
            var history = new ArrayList<DomainEvent>();
            var population = History.write(profile, history::add);
            log.append(history);
            long eventsBefore = log.read(event -> {});

            try (var house = new AuctionHouse(TestServer.address(), clock)) {
                Traffic.Result result;
                try (var _ = new AuctionCloser(house, clock)) {
                    result = Traffic.run(house, new Plan(profile, population, clock.instant().plusSeconds(1)), Duration.ZERO, length, clock);
                }
                long sent = result.commands().values().stream()
                        .flatMap(outcomes -> outcomes.values().stream()).mapToLong(Long::longValue).sum();
                assertEquals(20 + (200 - 10) * 5, sent, 5);
                assertTrue(result.commands().get("PlaceBid").get("accepted") > 300, result::toString);
                assertEquals(Map.of(), result.failures());
                assertTrue(result.latest().compareTo(Duration.ofSeconds(1)) < 0, result::toString);

                var checker = new Checker(eventsBefore);
                assertTrue(log.read(checker::read) > eventsBefore + 300);
                assertEquals(List.of(), checker.problems(house.record()));
            }
        }
    }

    @Test
    void counts_and_times_only_the_commands_due_after_the_warm_up() {
        var profile = new Profile(started, 100, 400, 50, 5, 20, Duration.ofSeconds(2), 200, 200_000);
        try (var log = new EventLog(TestServer.address())) {
            var history = new ArrayList<DomainEvent>();
            var population = History.write(profile, history::add);
            log.append(history);

            try (var house = new AuctionHouse(TestServer.address(), clock)) {
                var plan = new Plan(profile, population, clock.instant().plusSeconds(1));
                var result = Traffic.run(house, plan, Duration.ofSeconds(1), Duration.ofSeconds(1), clock);

                long sent = result.commands().values().stream()
                        .flatMap(outcomes -> outcomes.values().stream()).mapToLong(Long::longValue).sum();
                // 200 a second, of which 10 are the application's own settlements; no auctions opened at the start.
                assertEquals(190, sent, 5, result::toString);
                long timed = house.timings().times().entrySet().stream()
                        .filter(entry -> entry.getKey().startsWith("response "))
                        .mapToLong(entry -> entry.getValue().count()).sum();
                assertEquals(sent, timed);
            }
        }
    }

    /** If it waited, a server that stalls would get less work, and the stall would hardly show. */
    @Test
    void sends_commands_when_due_even_if_the_ones_before_take_long() {
        InstantSource slow = () -> {
            LockSupport.parkNanos(Duration.ofMillis(300).toNanos());
            return clock.instant();
        };
        var profile = new Profile(started, 100, 400, 50, 5, 20, Duration.ofSeconds(2), 200, 200_000);
        try (var log = new EventLog(TestServer.address())) {
            var history = new ArrayList<DomainEvent>();
            var population = History.write(profile, history::add);
            log.append(history);

            try (var house = new AuctionHouse(TestServer.address(), slow)) {
                var plan = new Plan(profile, population, clock.instant().plusSeconds(2));
                var result = Traffic.run(house, plan, Duration.ZERO, Duration.ofSeconds(1), clock);

                assertTrue(result.latest().compareTo(Duration.ofMillis(300)) < 0, result::toString);
                assertEquals(Map.of(), result.failures());
            }
        }
    }

    @Test
    void tells_why_commands_failed() {
        var profile = new Profile(started, 100, 400, 50, 5, 20, Duration.ofSeconds(2), 200, 200_000);
        var population = History.write(profile, event -> {});
        var house = new AuctionHouse(TestServer.address(), clock);
        house.close();

        var result = Traffic.run(house, new Plan(profile, population, clock.instant()), Duration.ZERO, Duration.ofMillis(100), clock);

        long failed = result.commands().values().stream()
                .mapToLong(outcomes -> outcomes.getOrDefault("failed", 0L)).sum();
        assertTrue(failed >= 20, result::toString);
        assertEquals(failed, result.failures().values().stream().mapToLong(Long::longValue).sum(), result::toString);
        assertTrue(result.failures().keySet().stream().allMatch(cause -> cause.contains("Exception")), result::toString);
    }
}
