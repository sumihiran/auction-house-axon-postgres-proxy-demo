package auctionhouse.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import auctionhouse.commands.BiddingState;
import auctionhouse.commands.EmailState;
import auctionhouse.commands.ItemState;
import auctionhouse.commands.OwnerState;
import auctionhouse.rules.Command.*;
import auctionhouse.rules.Decision.Accepted;
import auctionhouse.rules.Decision.Refused;
import auctionhouse.rules.DomainEvent.*;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.axonframework.eventsourcing.eventstore.AnnotationBasedTagResolver;
import org.axonframework.eventsourcing.eventstore.TagResolver;
import org.axonframework.messaging.core.MessageTypeResolver;
import org.axonframework.messaging.core.QualifiedName;
import org.axonframework.messaging.core.annotation.AnnotationMessageTypeResolver;
import org.axonframework.messaging.eventhandling.GenericEventMessage;
import org.axonframework.messaging.eventstreaming.EventCriteria;
import org.axonframework.messaging.eventstreaming.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Plays random commands on one growing log, and keeps books of its own to check the events against. */
class RandomPlayTest {

    private static final MessageTypeResolver TYPES = new AnnotationMessageTypeResolver();
    private static final TagResolver TAGS = new AnnotationBasedTagResolver();

    private final List<DomainEvent> log = new ArrayList<>();
    private final Map<DomainEvent, Selectable> selectable = new IdentityHashMap<>();
    private final Books books = new Books();
    private final Set<Refusal> refusals = EnumSet.noneOf(Refusal.class);
    private final Set<Class<?>> recorded = new HashSet<>();
    private long lastId;

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4})
    void the_rules_hold_whatever_is_asked(long seed) {
        var random = new Random(seed);
        Instant now = Instant.parse("2026-12-20T12:00:00Z");
        for (int i = 0; i < 4_000; i++) {
            now = now.plusMillis(random.nextInt(1_000));
            Command command = randomCommand(random, now);

            Decision decision = Rules.decide(command, reads(command), now);

            assertEquals(Rules.decide(command, log, now), decision, () -> "the events read are not enough for " + command);
            switch (decision) {
                case Refused(Refusal reason) -> refusals.add(reason);
                case Accepted(List<DomainEvent> events) -> events.forEach(event -> {
                    log.add(event);
                    selectable.put(event, Selectable.of(event));
                    recorded.add(event.getClass());
                    books.record(event);
                });
            }
        }
        assertEquals(EnumSet.allOf(Refusal.class), refusals, "the play reaches every refusal");
        assertEquals(Set.of(DomainEvent.class.getPermittedSubclasses()), recorded, "the play reaches every event");
    }

    /** Few participants and items, so that commands often meet. New things get an identifier nobody used. */
    private Command randomCommand(Random random, Instant now) {
        UUID participant = any(books.money.keySet(), random);
        UUID item = any(books.owners.keySet(), random);
        UUID auction = any(books.recentAuctions, random);
        String email = random.nextInt(30) + "@example.com";
        int kind = random.nextInt(100);
        if (kind < 3) {
            return new RegisterParticipant(newId(), email, 1 + random.nextInt(1_000));
        } else if (kind < 6) {
            return new ChangeEmail(participant, email);
        } else if (kind < 12) {
            return new DepositMoney(participant, 1 + random.nextInt(500));
        } else if (kind < 13) {
            return new RegisterItem(newId(), participant, "item");
        } else if (kind < 30) {
            UUID seller = random.nextInt(4) == 0 ? participant : books.owners.getOrDefault(item, participant);
            return new OpenAuction(newId(), item, seller, 1 + random.nextInt(50), now.plusSeconds(random.nextInt(60)));
        } else if (kind < 80) {
            BidPlaced leading = books.leading.get(auction);
            long toBeat = leading == null ? 20 : leading.amount();
            return new PlaceBid(auction, participant, Math.max(1, toBeat - 5 + random.nextInt(100)));
        }
        return new SettleAuction(auction);
    }

    /** One of those known, or now and then an identifier nobody knows. */
    private UUID any(Collection<UUID> known, Random random) {
        if (known.isEmpty() || random.nextInt(30) == 0) {
            return newId();
        }
        return known.stream().skip(random.nextInt(known.size())).findFirst().orElseThrow();
    }

    private UUID newId() {
        return new UUID(0, ++lastId);
    }

    /** The events a command reads: by its query, or as the design lists them if it has none yet. */
    private List<DomainEvent> reads(Command command) {
        Predicate<DomainEvent> isRead = switch (command) {
            case RegisterParticipant c -> matching(EmailState.criteria(c.email()));
            case RegisterItem c -> matching(OwnerState.criteria(c.owner()));
            case OpenAuction c -> matching(ItemState.criteria(c.item()));
            case PlaceBid c -> matching(BiddingState.criteria(c.target()));
            case ChangeEmail c -> event -> (isAbout(event, c.newEmail()) || isAbout(event, c.participant()))
                    && isAny(event, ParticipantRegistered.class, EmailChanged.class);
            case DepositMoney c -> event -> isAbout(event, c.participant()) && isAny(event, ParticipantRegistered.class);
            case SettleAuction c -> event -> isAbout(event, c.auction())
                    && isAny(event, AuctionOpened.class, BidPlaced.class, AuctionSettled.class, AuctionClosedUnsold.class);
        };
        return log.stream().filter(isRead).toList();
    }

    private Predicate<DomainEvent> matching(EventCriteria criteria) {
        return event -> criteria.matches(selectable.get(event).name(), selectable.get(event).tags());
    }

    /** What a query finds an event by, as the framework stores it. */
    private record Selectable(QualifiedName name, Set<Tag> tags) {
        static Selectable of(DomainEvent event) {
            var type = TYPES.resolveOrThrow(event);
            return new Selectable(type.qualifiedName(), TAGS.resolve(new GenericEventMessage(type, event)));
        }
    }

    /** Whether an event carries a tag with this value, as the design lists them. */
    private static boolean isAbout(DomainEvent event, Object value) {
        return switch (event) {
            case ParticipantRegistered e -> value.equals(e.participant()) || value.equals(e.email());
            case EmailChanged e -> value.equals(e.participant()) || value.equals(e.oldEmail()) || value.equals(e.newEmail());
            case MoneyDeposited e -> value.equals(e.participant());
            case ItemRegistered e -> value.equals(e.item());
            case AuctionOpened e -> value.equals(e.auction()) || value.equals(e.item());
            case BidPlaced e -> value.equals(e.auction()) || value.equals(e.bidder()) || value.equals(e.previousBidder());
            case AuctionSettled e -> value.equals(e.auction()) || value.equals(e.item())
                    || value.equals(e.seller()) || value.equals(e.winner());
            case AuctionClosedUnsold e -> value.equals(e.auction()) || value.equals(e.item());
        };
    }

    private static boolean isAny(DomainEvent event, Class<?>... types) {
        return List.of(types).contains(event.getClass());
    }

    /** Books kept the plain way, over everything at once, without using the rules' own models. */
    private static final class Books {
        private final Map<UUID, Long> money = new LinkedHashMap<>();
        private final Map<String, UUID> holders = new HashMap<>();
        private final Map<UUID, UUID> owners = new LinkedHashMap<>();
        private final Map<UUID, AuctionOpened> open = new HashMap<>();
        private final Map<UUID, BidPlaced> leading = new HashMap<>();
        private final Deque<UUID> recentAuctions = new ArrayDeque<>();
        private long deposited;

        void record(DomainEvent event) {
            switch (event) {
                case ParticipantRegistered e -> {
                    assertNull(holders.put(e.email(), e.participant()), "an address has one holder");
                    money.put(e.participant(), 0L);
                }
                case EmailChanged e -> {
                    assertEquals(e.participant(), holders.remove(e.oldEmail()), "the old address was theirs");
                    assertNull(holders.put(e.newEmail(), e.participant()), "an address has one holder");
                }
                case MoneyDeposited e -> {
                    pay(e.participant(), e.amount());
                    deposited += e.amount();
                }
                case ItemRegistered e -> {
                    assertTrue(money.containsKey(e.owner()), "the owner is registered");
                    owners.put(e.item(), e.owner());
                }
                case AuctionOpened e -> {
                    assertEquals(owners.get(e.item()), e.seller(), "the seller owns the item");
                    assertTrue(open.values().stream().noneMatch(other -> other.item().equals(e.item())),
                            "an item is in one open auction at most");
                    open.put(e.auction(), e);
                    recentAuctions.add(e.auction());
                    if (recentAuctions.size() > 10) {
                        recentAuctions.remove();
                    }
                }
                case BidPlaced e -> {
                    AuctionOpened auction = open.get(e.auction());
                    BidPlaced before = leading.put(e.auction(), e);
                    assertTrue(e.amount() >= auction.minimumPrice() && (before == null || e.amount() > before.amount()),
                            "a bid is the highest");
                    assertEquals(before == null ? null : before.bidder(), e.previousBidder(), "the bid names who it overtakes");
                    assertTrue(!e.bidder().equals(auction.seller()), "sellers don't bid on their own item");
                }
                case AuctionSettled e -> {
                    AuctionOpened auction = open.remove(e.auction());
                    BidPlaced winning = leading.remove(e.auction());
                    assertEquals(new AuctionSettled(auction.auction(), auction.item(), auction.seller(),
                            winning.bidder(), winning.amount()), e, "the highest bid wins");
                    pay(e.winner(), -e.price());
                    pay(e.seller(), e.price());
                    owners.put(e.item(), e.winner());
                }
                case AuctionClosedUnsold e -> {
                    assertEquals(e.item(), open.remove(e.auction()).item(), "the auction was open");
                    assertNull(leading.get(e.auction()), "nobody had bid");
                }
            }
            money.forEach((participant, amount) -> assertTrue(amount >= reservedBy(participant), "money is spent once"));
            assertEquals(deposited, money.values().stream().mapToLong(Long::longValue).sum(), "no money appears or vanishes");
        }

        private void pay(UUID participant, long amount) {
            money.merge(participant, amount, Long::sum);
        }

        private long reservedBy(UUID participant) {
            return leading.values().stream().filter(bid -> bid.bidder().equals(participant)).mapToLong(BidPlaced::amount).sum();
        }
    }
}
