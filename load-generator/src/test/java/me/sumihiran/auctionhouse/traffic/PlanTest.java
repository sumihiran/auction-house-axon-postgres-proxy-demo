package me.sumihiran.auctionhouse.traffic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import me.sumihiran.auctionhouse.rules.Command.*;
import me.sumihiran.auctionhouse.traffic.Step.Bid;
import me.sumihiran.auctionhouse.traffic.Step.Send;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link Plan}.
 */
class PlanTest {

    static final Instant START = Instant.parse("2026-12-20T12:00:00Z");
    static final Duration LENGTH = Duration.ofMinutes(5);
    static final Load AT_500 = load(500);
    static final Population POPULATION = History.write(Profile.standard(), event -> {});

    @Test
    void sends_each_kind_of_command_at_its_rate() {
        assertRates(500, Map.of("Bid", 440.0, "OpenAuction", 16.7, "DepositMoney", 13.0, "RegisterItem", 10.0,
                "RegisterParticipant", 2.0, "ChangeEmail", 1.0));
        assertRates(1_000, Map.of("Bid", 940.0, "OpenAuction", 16.7, "DepositMoney", 13.0, "RegisterItem", 10.0,
                "RegisterParticipant", 2.0, "ChangeEmail", 1.0));
    }

    private static void assertRates(int rate, Map<String, Double> expected) {
        var steps = steps(new Plan(Profile.standard(), POPULATION, START, load(rate)));
        // The auction house sends the settlements itself.
        assertEquals(rate - 16.7, steps.size() / 300.0, 1);
        var perSecond = steps.stream().collect(Collectors.groupingBy(PlanTest::kind, Collectors.counting()));
        assertEquals(expected.keySet(), perSecond.keySet());
        expected.forEach((kind, wanted) ->
                assertEquals(wanted, perSecond.get(kind) / 300.0, Math.max(0.3, wanted / 10), kind));
    }

    @Test
    void changes_the_rate_from_stage_to_stage() {
        var steps = steps(new Plan(Profile.standard(), POPULATION, START, Load.parse("100:60,1000:30,200:60", Duration.ZERO)));

        assertEquals(100 - 16.7, perSecond(steps, 0, 60), 0.1);
        assertEquals(1_000 - 16.7, perSecond(steps, 60, 90), 0.1);
        assertEquals(200 - 16.7, perSecond(steps, 90, 150), 0.1);
        assertEquals(200 - 16.7, perSecond(steps, 150, 300), 0.1, "the last one goes on");
        var opened = steps.stream().filter(step -> kind(step).equals("OpenAuction")).toList();
        assertEquals(16.7, perSecond(opened, 60, 90), 2, "only bids change with the rate");
    }

    private static double perSecond(List<Step> steps, int from, int to) {
        return (double) steps.stream()
                .filter(step -> step.due().compareTo(Duration.ofSeconds(from)) >= 0 && step.due().compareTo(Duration.ofSeconds(to)) < 0)
                .count() / (to - from);
    }

    @Test
    void refuses_a_rate_that_leaves_no_bids() {
        assertThrows(IllegalArgumentException.class,
                () -> new Plan(Profile.standard(), POPULATION, START, Load.parse("500:10,50:10", Duration.ZERO)));
    }

    @Test
    void keeps_a_thousand_auctions_open_from_the_start() {
        var plan = new Plan(Profile.standard(), POPULATION, START, AT_500);
        var auctions = new ArrayList<>(plan.openAtStart());
        assertEquals(1_000, auctions.size());
        var opened = new HashMap<UUID, Instant>();
        auctions.forEach(auction -> opened.put(auction.auction(), START));
        for (Step step : steps(plan)) {
            if (step instanceof Send(var due, OpenAuction open)) {
                auctions.add(open);
                opened.put(open.auction(), START.plus(due));
                assertEquals(START.plus(due).plusSeconds(60), open.closesAt());
            }
        }
        for (int second = 0; second < 300; second += 10) {
            Instant time = START.plusSeconds(second);
            long open = auctions.stream()
                    .filter(a -> !opened.get(a.auction()).isAfter(time) && a.closesAt().isAfter(time)).count();
            assertEquals(1_000, open, 100, "open after " + second + " s");
        }
        var owners = POPULATION.items().stream().collect(Collectors.toMap(Population.Item::id, Population.Item::owner));
        auctions.forEach(a -> assertEquals(owners.get(a.item()), a.seller()));
        assertEquals(auctions.size(), auctions.stream().map(OpenAuction::item).distinct().count(), "each item once");
    }

    @Test
    void bids_on_open_auctions_and_mostly_on_a_few() {
        var plan = new Plan(Profile.standard(), POPULATION, START, AT_500);
        var closes = new HashMap<UUID, Instant>();
        var opened = new HashMap<UUID, Instant>();
        var sellers = new HashMap<UUID, UUID>();
        for (var auction : plan.openAtStart()) {
            closes.put(auction.auction(), auction.closesAt());
            opened.put(auction.auction(), START.minusSeconds(60));
            sellers.put(auction.auction(), auction.seller());
        }
        var bids = new HashMap<UUID, Integer>();
        var bidders = new HashMap<UUID, Integer>();
        for (Step step : steps(plan)) {
            Instant now = START.plus(step.due());
            switch (step) {
                case Send(var _, OpenAuction open) -> {
                    closes.put(open.auction(), open.closesAt());
                    opened.put(open.auction(), now);
                    sellers.put(open.auction(), open.seller());
                }
                case Bid bid -> {
                    assertTrue(now.isBefore(closes.get(bid.auction())), "not over");
                    assertFalse(now.isBefore(opened.get(bid.auction()).plusSeconds(1)), "given time to open");
                    assertNotEquals(sellers.get(bid.auction()), bid.bidder());
                    assertTrue(bid.raise() > 0);
                    bids.merge(bid.auction(), 1, Integer::sum);
                    bidders.merge(bid.bidder(), 1, Integer::sum);
                }
                default -> {}
            }
        }
        int all = bids.values().stream().mapToInt(i -> i).sum();
        // One auction in a hundred gets a tenth of the bids.
        int headlines = bids.values().stream().sorted((a, b) -> b - a).limit(bids.size() / 100).mapToInt(i -> i).sum();
        assertEquals(0.10, (double) headlines / all, 0.02);
        int busiest = bidders.values().stream().sorted((a, b) -> b - a).limit(2_000).mapToInt(i -> i).sum();
        assertEquals(0.50, (double) busiest / all, 0.03);
    }

    @Test
    void asks_for_a_taken_address_now_and_then() {
        var held = new HashSet<String>();
        POPULATION.participants().forEach(id -> held.add(Population.email(id)));
        int taken = 0;
        int all = 0;
        var current = new HashMap<UUID, String>();
        for (Step step : steps(new Plan(Profile.standard(), POPULATION, START, AT_500))) {
            if (step instanceof Send(var _, RegisterParticipant register)) {
                all++;
                taken += held.add(register.email()) ? 0 : 1;
            } else if (step instanceof Send(var _, ChangeEmail change)) {
                held.remove(current.getOrDefault(change.participant(), Population.email(change.participant())));
                current.put(change.participant(), change.newEmail());
                assertTrue(held.add(change.newEmail()));
            }
        }
        assertEquals(0.05, (double) taken / all, 0.03);
    }

    @Test
    void is_the_same_every_time() {
        var profile = Profile.standard();
        assertEquals(steps(new Plan(profile, POPULATION, START, AT_500)), steps(new Plan(profile, POPULATION, START, AT_500)));
    }

    private static Load load(int rate) {
        return new Load(List.of(new Load.Stage(rate, LENGTH, true)));
    }

    private static List<Step> steps(Plan plan) {
        var steps = new ArrayList<Step>();
        for (Step step = plan.next(); step.due().compareTo(LENGTH) < 0; step = plan.next()) {
            assertTrue(steps.isEmpty() || !step.due().minus(steps.getLast().due()).isNegative(), "in order");
            steps.add(step);
        }
        return steps;
    }

    private static String kind(Step step) {
        return step instanceof Send(var _, var command) ? command.getClass().getSimpleName() : "Bid";
    }
}
