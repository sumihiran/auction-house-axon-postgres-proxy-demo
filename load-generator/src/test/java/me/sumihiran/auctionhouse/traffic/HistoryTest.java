package me.sumihiran.auctionhouse.traffic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import me.sumihiran.auctionhouse.checker.Checker;
import me.sumihiran.auctionhouse.checker.CommandRecord;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.rules.DomainEvent.*;
import me.sumihiran.auctionhouse.traffic.Population.Item;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link History}.
 */
class HistoryTest {

    private final List<DomainEvent> events = new ArrayList<>();
    private final Population population = History.write(Profile.standard(), events::add);

    @Test
    void is_as_large_as_planned() {
        assertEquals(20_000, count(ParticipantRegistered.class));
        assertEquals(50_000, count(ItemRegistered.class));
        assertEquals(45_000, count(AuctionOpened.class));
        assertEquals(45_000 * 20, count(BidPlaced.class));
        assertEquals(45_000, count(AuctionSettled.class));
        assertEquals(20_000, population.participants().size());
    }

    @Test
    void could_have_happened() {
        var checker = new Checker(events.size());
        events.forEach(checker::read);

        assertEquals(List.of(), checker.problems(new CommandRecord()));
        assertEquals(Map.of(), openAuctionsAfter(events), "all auctions are closed");
    }

    @Test
    void knows_who_owns_what_at_the_end() {
        var owners = new HashMap<UUID, UUID>();
        for (var event : events) {
            switch (event) {
                case ItemRegistered e -> owners.put(e.item(), e.owner());
                case AuctionSettled e -> owners.put(e.item(), e.winner());
                default -> {}
            }
        }
        assertEquals(owners, population.items().stream().collect(HashMap::new, (map, i) -> map.put(i.id(), i.owner()), Map::putAll));
        assertEquals(50_000, population.items().stream().map(Item::id).distinct().count());
    }

    /**
     * The length of a history sets how much a bid has to read, and so most of what a run measures.
     */
    @Test
    void gives_a_tenth_of_the_participants_long_histories() {
        var lengths = new HashMap<UUID, Integer>();
        for (var event : events) {
            switch (event) {
                case ParticipantRegistered e -> lengths.merge(e.participant(), 1, Integer::sum);
                case MoneyDeposited e -> lengths.merge(e.participant(), 1, Integer::sum);
                case BidPlaced e -> Stream.of(e.bidder(), e.previousBidder()).filter(Objects::nonNull)
                        .forEach(id -> lengths.merge(id, 1, Integer::sum));
                case AuctionSettled e -> {
                    lengths.merge(e.winner(), 1, Integer::sum);
                    lengths.merge(e.seller(), 1, Integer::sum);
                }
                default -> {}
            }
        }
        var sorted = lengths.values().stream().sorted().toList();
        double others = sorted.subList(0, 18_000).stream().mapToInt(i -> i).average().orElseThrow();
        double busy = sorted.subList(18_000, 20_000).stream().mapToInt(i -> i).average().orElseThrow();
        assertEquals(50, others, 5);
        assertEquals(450, busy, 45);
    }

    @Test
    void is_the_same_every_time() {
        var again = new ArrayList<DomainEvent>();
        assertEquals(population, History.write(Profile.standard(), again::add));
        assertTrue(events.equals(again));
        assertTrue(!again.isEmpty());
    }

    private long count(Class<?> type) {
        return events.stream().filter(type::isInstance).count();
    }

    private static Map<UUID, AuctionOpened> openAuctionsAfter(List<DomainEvent> events) {
        var open = new HashMap<UUID, AuctionOpened>();
        for (var event : events) {
            switch (event) {
                case AuctionOpened e -> open.put(e.auction(), e);
                case AuctionSettled e -> open.remove(e.auction());
                case AuctionClosedUnsold e -> open.remove(e.auction());
                default -> {}
            }
        }
        return open;
    }
}
