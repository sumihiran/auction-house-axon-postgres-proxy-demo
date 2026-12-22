package me.sumihiran.auctionhouse.checker;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import me.sumihiran.auctionhouse.commands.BiddingState;
import me.sumihiran.auctionhouse.commands.EmailChangeState;
import me.sumihiran.auctionhouse.commands.EmailState;
import me.sumihiran.auctionhouse.commands.ItemState;
import me.sumihiran.auctionhouse.commands.ParticipantState;
import me.sumihiran.auctionhouse.commands.SettlementState;
import me.sumihiran.auctionhouse.rules.Command;
import me.sumihiran.auctionhouse.rules.Command.*;
import me.sumihiran.auctionhouse.rules.Decision;
import me.sumihiran.auctionhouse.rules.Decision.Accepted;
import me.sumihiran.auctionhouse.rules.Decision.Refused;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.rules.DomainEvent.*;
import me.sumihiran.auctionhouse.rules.Refusal;
import me.sumihiran.auctionhouse.rules.Rules;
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

/**
 * Tests that play random commands on one growing log, and have the {@link Checker} look for
 * mistakes of the rules.
 */
class RandomPlayTest {

    private static final MessageTypeResolver TYPES = new AnnotationMessageTypeResolver();
    private static final TagResolver TAGS = new AnnotationBasedTagResolver();

    private final List<DomainEvent> log = new ArrayList<>();
    private final Map<DomainEvent, Selectable> selectable = new IdentityHashMap<>();
    private final Known known = new Known();
    private final Checker checker = new Checker(0);
    private final CommandRecord record = new CommandRecord();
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
            record.ended(command, decision, null);
            switch (decision) {
                case Refused(Refusal reason) -> refusals.add(reason);
                case Accepted(List<DomainEvent> events) -> events.forEach(event -> {
                    log.add(event);
                    selectable.put(event, Selectable.of(event));
                    recorded.add(event.getClass());
                    known.add(event);
                    checker.read(event);
                });
            }
        }
        assertEquals(List.of(), checker.problems(record));
        assertEquals(EnumSet.allOf(Refusal.class), refusals, "the play reaches every refusal");
        assertEquals(Set.of(DomainEvent.class.getPermittedSubclasses()), recorded, "the play reaches every event");
    }

    /**
     * Create a command among few participants and items, so that commands often meet. New things
     * get an identifier that nobody used.
     */
    private Command randomCommand(Random random, Instant now) {
        UUID participant = any(known.participants, random);
        UUID item = any(known.owners.keySet(), random);
        UUID auction = any(known.recentAuctions, random);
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
            UUID seller = random.nextInt(4) == 0 ? participant : known.owners.getOrDefault(item, participant);
            return new OpenAuction(newId(), item, seller, 1 + random.nextInt(50), now.plusSeconds(random.nextInt(60)));
        } else if (kind < 80) {
            long toBeat = known.leadingBids.getOrDefault(auction, 20L);
            return new PlaceBid(auction, participant, Math.max(1, toBeat - 5 + random.nextInt(100)));
        }
        return new SettleAuction(auction);
    }

    /**
     * Pick one of the candidates or, now and then, an identifier that nobody knows.
     */
    private UUID any(Collection<UUID> candidates, Random random) {
        if (candidates.isEmpty() || random.nextInt(30) == 0) {
            return newId();
        }
        return candidates.stream().skip(random.nextInt(candidates.size())).findFirst().orElseThrow();
    }

    private UUID newId() {
        return new UUID(0, ++lastId);
    }

    /**
     * Return the events that a command reads.
     */
    private List<DomainEvent> reads(Command command) {
        Predicate<DomainEvent> isRead = switch (command) {
            case RegisterParticipant c -> matching(EmailState.criteria(c.email()));
            case RegisterItem c -> matching(ParticipantState.criteria(c.owner()));
            case OpenAuction c -> matching(ItemState.criteria(c.item()));
            case PlaceBid c -> matching(BiddingState.criteria(c.target()));
            case ChangeEmail c -> matching(EmailChangeState.criteria(c.target()));
            case DepositMoney c -> matching(ParticipantState.criteria(c.participant()));
            case SettleAuction c -> matching(SettlementState.criteria(c.auction()));
        };
        return log.stream().filter(isRead).toList();
    }

    private Predicate<DomainEvent> matching(EventCriteria criteria) {
        return event -> criteria.matches(selectable.get(event).name(), selectable.get(event).tags());
    }

    /**
     * What a query finds an event by, as the framework stores it.
     */
    private record Selectable(QualifiedName name, Set<Tag> tags) {
        static Selectable of(DomainEvent event) {
            var type = TYPES.resolveOrThrow(event);
            return new Selectable(type.qualifiedName(), TAGS.resolve(new GenericEventMessage(type, event)));
        }
    }

    /**
     * The participants, items, and auctions that commands can be about.
     */
    private static final class Known {
        private final Set<UUID> participants = new LinkedHashSet<>();
        private final Map<UUID, UUID> owners = new LinkedHashMap<>();
        private final Map<UUID, Long> leadingBids = new HashMap<>();
        private final Deque<UUID> recentAuctions = new ArrayDeque<>();

        void add(DomainEvent event) {
            switch (event) {
                case ParticipantRegistered e -> participants.add(e.participant());
                case ItemRegistered e -> owners.put(e.item(), e.owner());
                case AuctionOpened e -> {
                    recentAuctions.add(e.auction());
                    if (recentAuctions.size() > 10) {
                        recentAuctions.remove();
                    }
                }
                case BidPlaced e -> leadingBids.put(e.auction(), e.amount());
                case AuctionSettled e -> owners.put(e.item(), e.winner());
                default -> {}
            }
        }
    }
}
