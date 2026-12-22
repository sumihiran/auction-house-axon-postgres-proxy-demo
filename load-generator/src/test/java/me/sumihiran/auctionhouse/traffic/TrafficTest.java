package me.sumihiran.auctionhouse.traffic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import me.sumihiran.auctionhouse.AuctionHouseService;
import me.sumihiran.auctionhouse.TestServer;
import me.sumihiran.auctionhouse.checker.Checker;
import me.sumihiran.auctionhouse.checker.CommandRecord;
import me.sumihiran.auctionhouse.client.AuctionHouseClient;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.store.EventLog;
import org.junit.jupiter.api.Test;

/**
 * Tests that {@link Traffic} sends a plan's commands on time, and tells how they ended.
 */
class TrafficTest {

    /**
     * Earlier than any closing time in the other tests, whose auctions may be on the same server.
     */
    private static final Instant EVENING = Instant.parse("2026-12-18T20:00:00Z");

    private final long started = System.nanoTime();
    private final InstantSource clock = () -> EVENING.plusNanos(System.nanoTime() - started);
    private final Profile profile = new Profile(started, 100, 400, 50, 5, 20, Duration.ofSeconds(2), 200_000);
    private final CommandRecord record = new CommandRecord();

    @Test
    void follows_the_plan_and_leaves_a_store_that_is_right() throws IOException {
        var load = Load.parse("200:5", Duration.ZERO);
        try (var log = new EventLog(TestServer.address())) {
            var population = fill(log);
            long eventsBefore = log.read(event -> {});

            try (var service = new AuctionHouseService(TestServer.address(), 0, clock); var house = clientOf(service)) {
                var result = Traffic.run(house, plan(population, load, 1), load, clock).getFirst();

                // 200 a second, of which 10 are the auction house's own settlements.
                assertEquals((200 - 10) * 5, sent(result), 5);
                assertTrue(result.commands().get("PlaceBid").get("accepted") > 300, result::toString);
                assertEquals(Map.of(), result.failures());
                assertTrue(result.latest().compareTo(Duration.ofSeconds(1)) < 0, result::toString);

                waitUntilSettled(house);
                var checker = new Checker(eventsBefore);
                assertTrue(log.read(checker::read) > eventsBefore + 300);
                assertEquals(List.of(), checker.problems(record));
            }
        }
    }

    @Test
    void tells_the_stages_apart() throws IOException {
        var load = Load.parse("100:2,400:2", Duration.ofSeconds(1));
        try (var log = new EventLog(TestServer.address())) {
            var population = fill(log);

            try (var service = new AuctionHouseService(TestServer.address(), 0, clock); var house = clientOf(service)) {
                var plan = plan(population, load, 1);
                var results = Traffic.run(house, plan, load, clock);

                assertEquals(load.stages(), results.stream().map(Traffic.Result::stage).toList());
                assertEquals(plan.start().plusSeconds(3), results.getLast().from());
                assertEquals(90, sent(results.get(0)), 5);
                assertEquals(180, sent(results.get(1)), 5);
                assertEquals(780, sent(results.get(2)), 5);
                for (var result : results) {
                    long timed = result.responses().times().values().stream().mapToLong(times -> times.count()).sum();
                    assertEquals(sent(result), timed);
                    // Every command reads, and so do 10 settlements a second and any retries.
                    long reads = result.server().times().get("read").count();
                    assertEquals(sent(result) + 10 * result.stage().length().toSeconds() + result.conflicts(), reads, 0.15 * reads + 10);
                }
            }
        }
    }

    /**
     * If the traffic waited, a server that stalls would get less work, and the stall would hardly
     * show.
     */
    @Test
    void sends_commands_when_due_even_if_the_ones_before_take_long() throws IOException {
        var pause = new AtomicReference<>(Duration.ofMillis(300));
        var load = Load.parse("200:1", Duration.ZERO);
        try (var log = new EventLog(TestServer.address())) {
            var population = fill(log);

            try (var service = new AuctionHouseService(TestServer.address(), 0, slowed(pause)); var house = clientOf(service)) {
                var result = Traffic.run(house, plan(population, load, 3), load, clock).getFirst();

                assertTrue(result.latest().compareTo(Duration.ofMillis(300)) < 0, result::toString);
                assertEquals(Map.of(), result.failures());
                pause.set(Duration.ZERO);
            }
        }
    }

    @Test
    void sends_no_more_while_too_many_are_on_their_way() throws IOException {
        var pause = new AtomicReference<>(Duration.ZERO);
        var load = Load.parse("3000:2", Duration.ZERO);
        try (var log = new EventLog(TestServer.address())) {
            var population = fill(log);

            try (var service = new AuctionHouseService(TestServer.address(), 0, slowed(pause)); var house = clientOf(service)) {
                var plan = plan(population, load, 1);
                pause.set(Duration.ofSeconds(4));
                var result = Traffic.run(house, plan, load, clock).getFirst();
                pause.set(Duration.ZERO);

                long notSent = result.commands().values().stream().mapToLong(outcomes -> outcomes.getOrDefault("not sent", 0L)).sum();
                assertTrue(notSent > 1_000, result::toString);
                assertEquals((3_000 - 10) * 2, sent(result), 30, "all are accounted for");
                assertTrue(result.latest().compareTo(Duration.ofSeconds(1)) < 0, result::toString);
            }
        }
    }

    @Test
    void tells_why_commands_failed() throws IOException {
        var load = Load.parse("200:1", Duration.ZERO);
        var population = History.write(profile, event -> {});
        var service = new AuctionHouseService(TestServer.address(), 0, clock);
        try (var house = clientOf(service)) {
            service.close();

            var result = Traffic.run(house, plan(population, load, 1), load, clock).getFirst();

            long failed = result.commands().values().stream().mapToLong(outcomes -> outcomes.getOrDefault("failed", 0L)).sum();
            assertEquals(190, failed, 5, result::toString);
            assertEquals(failed, result.failures().values().stream().mapToLong(Long::longValue).sum(), result::toString);
            assertTrue(result.failures().keySet().stream().allMatch(cause -> cause.contains("Exception")), result::toString);
        }
    }

    private Population fill(EventLog log) {
        var history = new ArrayList<DomainEvent>();
        var population = History.write(profile, history::add);
        log.append(history);
        return population;
    }

    private Plan plan(Population population, Load load, int secondsFromNow) {
        return new Plan(profile, population, clock.instant().plusSeconds(secondsFromNow), load);
    }

    private AuctionHouseClient clientOf(AuctionHouseService service) {
        return new AuctionHouseClient("http://localhost:" + service.port(), record);
    }

    /**
     * Return a clock that takes its time to answer, and holds up every decision that asks it.
     */
    private InstantSource slowed(AtomicReference<Duration> pause) {
        return () -> {
            LockSupport.parkNanos(pause.get().toNanos());
            return clock.instant();
        };
    }

    private static long sent(Traffic.Result result) {
        return result.commands().values().stream()
                .flatMap(outcomes -> outcomes.values().stream()).mapToLong(Long::longValue).sum();
    }

    /**
     * Wait until the auctions of these tests are settled. Those of other tests close later.
     */
    private static void waitUntilSettled(AuctionHouseClient house) {
        for (int i = 0; i < 150; i++) {
            if (house.openAuctions().values().stream().allMatch(auction -> auction.closesAt().isAfter(EVENING.plusSeconds(3_600)))) {
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(100).toNanos());
        }
        throw new AssertionError("auctions are still open: " + house.openAuctions());
    }
}
