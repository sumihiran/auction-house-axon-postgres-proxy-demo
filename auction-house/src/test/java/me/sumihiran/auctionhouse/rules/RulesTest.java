package me.sumihiran.auctionhouse.rules;

import static me.sumihiran.auctionhouse.rules.Refusal.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import me.sumihiran.auctionhouse.rules.Command.*;
import me.sumihiran.auctionhouse.rules.DomainEvent.*;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link Rules}, grouped by command.
 */
class RulesTest {

    static final UUID ALICE = new UUID(1, 1);
    static final UUID BOB = new UUID(1, 2);
    static final UUID CAROL = new UUID(1, 3);
    static final UUID VASE = new UUID(2, 1);
    static final UUID CLOCK = new UUID(2, 2);
    static final UUID VASE_AUCTION = new UUID(3, 1);
    static final UUID CLOCK_AUCTION = new UUID(3, 2);
    static final Instant CLOSING = Instant.parse("2026-12-20T12:00:00Z");
    static final Instant BEFORE = CLOSING.minusMillis(1);

    static final DomainEvent ALICE_REGISTERED = new ParticipantRegistered(ALICE, "alice@example.com");
    static final DomainEvent BOB_REGISTERED = new ParticipantRegistered(BOB, "bob@example.com");
    static final DomainEvent VASE_REGISTERED = new ItemRegistered(VASE, ALICE, "vase");

    /**
     * An auction in which Alice sells the vase for 100 or more.
     */
    static final DomainEvent VASE_OPENED = new AuctionOpened(VASE_AUCTION, VASE, ALICE, 100, CLOSING);
    static final DomainEvent CLOCK_OPENED = new AuctionOpened(CLOCK_AUCTION, CLOCK, ALICE, 100, CLOSING);

    static Decision decide(Command command, DomainEvent... history) {
        return Rules.decide(command, List.of(history), BEFORE);
    }

    static void assertAccepted(Decision decision, DomainEvent... events) {
        assertEquals(Decision.accept(events), decision);
    }

    static void assertRefused(Refusal reason, Decision decision) {
        assertEquals(Decision.refuse(reason), decision);
    }

    @Nested
    class RegisteringAParticipant {
        final Command register = new RegisterParticipant(CAROL, "carol@example.com", 500);

        @Test
        void records_the_participant_and_the_opening_deposit() {
            assertAccepted(decide(register),
                    new ParticipantRegistered(CAROL, "carol@example.com"), new MoneyDeposited(CAROL, 500));
        }

        @Test
        void is_refused_when_someone_registered_with_the_address() {
            assertRefused(EMAIL_TAKEN, decide(register, new ParticipantRegistered(BOB, "carol@example.com")));
        }

        @Test
        void is_refused_when_someone_changed_to_the_address() {
            assertRefused(EMAIL_TAKEN, decide(register, new EmailChanged(BOB, "bob@example.com", "carol@example.com")));
        }

        @Test
        void can_use_an_address_its_holder_gave_up() {
            assertAccepted(decide(register,
                            new ParticipantRegistered(BOB, "carol@example.com"),
                            new EmailChanged(BOB, "carol@example.com", "bob@example.com")),
                    new ParticipantRegistered(CAROL, "carol@example.com"), new MoneyDeposited(CAROL, 500));
        }
    }

    @Nested
    class ChangingAnEmailAddress {
        final Command change = new ChangeEmail(BOB, "new@example.com");

        @Test
        void records_the_old_and_the_new_address() {
            assertAccepted(decide(change, BOB_REGISTERED), new EmailChanged(BOB, "bob@example.com", "new@example.com"));
        }

        @Test
        void starts_from_the_address_last_changed_to() {
            assertAccepted(decide(change, BOB_REGISTERED, new EmailChanged(BOB, "bob@example.com", "second@example.com")),
                    new EmailChanged(BOB, "second@example.com", "new@example.com"));
        }

        @Test
        void is_refused_when_someone_holds_the_address() {
            assertRefused(EMAIL_TAKEN, decide(change, BOB_REGISTERED, new ParticipantRegistered(ALICE, "new@example.com")));
        }

        @Test
        void is_refused_when_the_participant_holds_the_address_already() {
            assertRefused(EMAIL_TAKEN, decide(new ChangeEmail(BOB, "bob@example.com"), BOB_REGISTERED));
        }

        @Test
        void is_refused_for_an_unknown_participant() {
            assertRefused(UNKNOWN_PARTICIPANT, decide(change, ALICE_REGISTERED));
        }
    }

    @Nested
    class DepositingMoney {
        @Test
        void records_the_deposit() {
            assertAccepted(decide(new DepositMoney(BOB, 50), BOB_REGISTERED), new MoneyDeposited(BOB, 50));
        }

        @Test
        void is_refused_for_an_unknown_participant() {
            assertRefused(UNKNOWN_PARTICIPANT, decide(new DepositMoney(BOB, 50), ALICE_REGISTERED));
        }
    }

    @Nested
    class RegisteringAnItem {
        @Test
        void records_the_item() {
            assertAccepted(decide(new RegisterItem(VASE, ALICE, "vase"), ALICE_REGISTERED), VASE_REGISTERED);
        }

        @Test
        void is_refused_for_an_unknown_owner() {
            assertRefused(UNKNOWN_PARTICIPANT, decide(new RegisterItem(VASE, ALICE, "vase"), BOB_REGISTERED));
        }
    }

    @Nested
    class OpeningAnAuction {
        final Command open = new OpenAuction(VASE_AUCTION, VASE, ALICE, 100, CLOSING);

        @Test
        void records_the_auction() {
            assertAccepted(decide(open, VASE_REGISTERED), VASE_OPENED);
        }

        @Test
        void is_refused_for_an_unknown_item() {
            assertRefused(UNKNOWN_ITEM, decide(open));
        }

        @Test
        void is_refused_when_the_seller_does_not_own_the_item() {
            assertRefused(NOT_THE_OWNER, decide(new OpenAuction(VASE_AUCTION, VASE, BOB, 100, CLOSING), VASE_REGISTERED));
        }

        @Test
        void is_refused_when_the_seller_sold_the_item() {
            assertRefused(NOT_THE_OWNER, decide(open, VASE_REGISTERED,
                    new AuctionOpened(CLOCK_AUCTION, VASE, ALICE, 100, CLOSING),
                    new AuctionSettled(CLOCK_AUCTION, VASE, ALICE, BOB, 150)));
        }

        @Test
        void is_refused_when_the_item_is_up_for_auction() {
            assertRefused(ALREADY_UP_FOR_AUCTION, decide(open, VASE_REGISTERED,
                    new AuctionOpened(CLOCK_AUCTION, VASE, ALICE, 100, CLOSING)));
        }

        @Test
        void is_allowed_for_whoever_bought_the_item() {
            assertAccepted(decide(new OpenAuction(VASE_AUCTION, VASE, BOB, 200, CLOSING), VASE_REGISTERED,
                            new AuctionOpened(CLOCK_AUCTION, VASE, ALICE, 100, CLOSING),
                            new AuctionSettled(CLOCK_AUCTION, VASE, ALICE, BOB, 150)),
                    new AuctionOpened(VASE_AUCTION, VASE, BOB, 200, CLOSING));
        }

        @Test
        void is_allowed_again_after_the_item_went_unsold() {
            assertAccepted(decide(open, VASE_REGISTERED,
                            new AuctionOpened(CLOCK_AUCTION, VASE, ALICE, 100, CLOSING),
                            new AuctionClosedUnsold(CLOCK_AUCTION, VASE)),
                    VASE_OPENED);
        }
    }

    @Nested
    class PlacingABid {
        static final DomainEvent BOB_HAS_200 = new MoneyDeposited(BOB, 200);
        static final DomainEvent CAROL_LEADS_AT_120 = new BidPlaced(VASE_AUCTION, CAROL, 120, null);

        Command bid(long amount) {
            return new PlaceBid(VASE_AUCTION, BOB, amount);
        }

        @Test
        void is_accepted_at_the_minimum_price() {
            assertAccepted(decide(bid(100), VASE_OPENED, BOB_REGISTERED, BOB_HAS_200),
                    new BidPlaced(VASE_AUCTION, BOB, 100, null));
        }

        @Test
        void names_the_bidder_it_overtakes() {
            assertAccepted(decide(bid(121), VASE_OPENED, BOB_REGISTERED, BOB_HAS_200, CAROL_LEADS_AT_120),
                    new BidPlaced(VASE_AUCTION, BOB, 121, CAROL));
        }

        @Test
        void can_take_all_the_money_a_bidder_has() {
            assertAccepted(decide(bid(200), VASE_OPENED, BOB_REGISTERED, BOB_HAS_200),
                    new BidPlaced(VASE_AUCTION, BOB, 200, null));
        }

        @Test
        void is_refused_for_an_unknown_auction() {
            assertRefused(UNKNOWN_AUCTION, decide(bid(100), CLOCK_OPENED, BOB_REGISTERED, BOB_HAS_200));
        }

        @Test
        void is_refused_for_an_unknown_bidder() {
            assertRefused(UNKNOWN_PARTICIPANT, decide(bid(100), VASE_OPENED, ALICE_REGISTERED));
        }

        @Test
        void is_refused_from_the_closing_time_on() {
            assertRefused(AUCTION_OVER,
                    Rules.decide(bid(100), List.of(VASE_OPENED, BOB_REGISTERED, BOB_HAS_200), CLOSING));
        }

        @Test
        void is_refused_after_the_auction_was_settled() {
            assertRefused(AUCTION_OVER, decide(bid(150), VASE_OPENED, BOB_REGISTERED, BOB_HAS_200, CAROL_LEADS_AT_120,
                    new AuctionSettled(VASE_AUCTION, VASE, ALICE, CAROL, 120)));
        }

        @Test
        void is_refused_after_the_auction_closed_unsold() {
            assertRefused(AUCTION_OVER, decide(bid(150), VASE_OPENED, BOB_REGISTERED, BOB_HAS_200,
                    new AuctionClosedUnsold(VASE_AUCTION, VASE)));
        }

        @Test
        void is_refused_for_the_seller() {
            assertRefused(BIDDER_IS_SELLER, decide(new PlaceBid(VASE_AUCTION, ALICE, 100),
                    VASE_OPENED, ALICE_REGISTERED, new MoneyDeposited(ALICE, 200)));
        }

        @Test
        void is_refused_for_whoever_leads() {
            assertRefused(ALREADY_LEADING, decide(bid(150), VASE_OPENED, BOB_REGISTERED, BOB_HAS_200,
                    new BidPlaced(VASE_AUCTION, BOB, 100, null)));
        }

        @Test
        void is_refused_below_the_minimum_price() {
            assertRefused(BID_TOO_LOW, decide(bid(99), VASE_OPENED, BOB_REGISTERED, BOB_HAS_200));
        }

        @Test
        void is_refused_at_the_leading_bid() {
            assertRefused(BID_TOO_LOW, decide(bid(120), VASE_OPENED, BOB_REGISTERED, BOB_HAS_200, CAROL_LEADS_AT_120));
        }

        @Test
        void is_refused_above_the_money_a_bidder_has() {
            assertRefused(NOT_ENOUGH_MONEY, decide(bid(201), VASE_OPENED, BOB_REGISTERED, BOB_HAS_200));
        }

        @Test
        void cannot_spend_money_reserved_by_another_bid() {
            assertRefused(NOT_ENOUGH_MONEY, decide(bid(101), VASE_OPENED, BOB_REGISTERED, BOB_HAS_200,
                    new BidPlaced(CLOCK_AUCTION, BOB, 100, null)));
        }

        @Test
        void can_spend_money_again_once_outbid() {
            assertAccepted(decide(bid(200), VASE_OPENED, BOB_REGISTERED, BOB_HAS_200,
                            new BidPlaced(CLOCK_AUCTION, BOB, 100, null),
                            new BidPlaced(CLOCK_AUCTION, CAROL, 110, BOB)),
                    new BidPlaced(VASE_AUCTION, BOB, 200, null));
        }

        @Test
        void cannot_spend_money_paid_for_an_item() {
            DomainEvent[] boughtTheClockFor100 = {VASE_OPENED, BOB_REGISTERED, BOB_HAS_200,
                    new BidPlaced(CLOCK_AUCTION, BOB, 100, null),
                    new AuctionSettled(CLOCK_AUCTION, CLOCK, ALICE, BOB, 100)};
            assertRefused(NOT_ENOUGH_MONEY, decide(bid(101), boughtTheClockFor100));
            assertAccepted(decide(bid(100), boughtTheClockFor100), new BidPlaced(VASE_AUCTION, BOB, 100, null));
        }

        @Test
        void can_spend_the_money_from_a_sale() {
            assertAccepted(decide(bid(300), VASE_OPENED, BOB_REGISTERED, BOB_HAS_200,
                            new AuctionSettled(CLOCK_AUCTION, CLOCK, BOB, CAROL, 100)),
                    new BidPlaced(VASE_AUCTION, BOB, 300, null));
        }
    }

    @Nested
    class SettlingAnAuction {
        final Command settle = new SettleAuction(VASE_AUCTION);

        Decision atClosing(DomainEvent... history) {
            return Rules.decide(settle, List.of(history), CLOSING);
        }

        @Test
        void sells_the_item_to_whoever_leads() {
            assertAccepted(atClosing(VASE_OPENED, new BidPlaced(VASE_AUCTION, BOB, 100, null),
                            new BidPlaced(VASE_AUCTION, CAROL, 120, BOB)),
                    new AuctionSettled(VASE_AUCTION, VASE, ALICE, CAROL, 120));
        }

        @Test
        void closes_an_auction_without_bids_unsold() {
            assertAccepted(atClosing(VASE_OPENED), new AuctionClosedUnsold(VASE_AUCTION, VASE));
        }

        @Test
        void is_refused_before_the_closing_time() {
            assertRefused(STILL_OPEN, decide(settle, VASE_OPENED));
        }

        @Test
        void is_refused_for_an_unknown_auction() {
            assertRefused(UNKNOWN_AUCTION, atClosing(CLOCK_OPENED));
        }

        @Test
        void adds_nothing_to_a_settled_auction() {
            assertAccepted(atClosing(VASE_OPENED, new BidPlaced(VASE_AUCTION, BOB, 100, null),
                    new AuctionSettled(VASE_AUCTION, VASE, ALICE, BOB, 100)));
        }

        @Test
        void adds_nothing_to_an_auction_that_closed_unsold() {
            assertAccepted(atClosing(VASE_OPENED, new AuctionClosedUnsold(VASE_AUCTION, VASE)));
        }
    }

    @Test
    void an_amount_must_be_more_than_zero() {
        assertThrows(IllegalArgumentException.class, () -> new RegisterParticipant(BOB, "bob@example.com", 0));
        assertThrows(IllegalArgumentException.class, () -> new DepositMoney(BOB, -1));
        assertThrows(IllegalArgumentException.class, () -> new OpenAuction(VASE_AUCTION, VASE, ALICE, 0, CLOSING));
        assertThrows(IllegalArgumentException.class, () -> new PlaceBid(VASE_AUCTION, BOB, 0));
    }
}
