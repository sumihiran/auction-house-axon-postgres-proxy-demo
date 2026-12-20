package auctionhouse.rules;

import java.time.Instant;
import java.util.UUID;
import org.axonframework.modelling.annotation.TargetEntityId;

/**
 * A request to change something in the auction house. Amounts are whole cents and more than zero.
 *
 * <p>The client makes the identifiers of new participants, items, and auctions. The rules don't
 * check that they are new, because the events a decision reads can't show it.
 *
 * <p>{@code @TargetEntityId} marks what the framework finds those events by.
 */
public sealed interface Command {

    record RegisterParticipant(UUID participant, @TargetEntityId String email, long openingDeposit) implements Command {
        public RegisterParticipant {
            requirePositive(openingDeposit);
        }
    }

    record ChangeEmail(UUID participant, String newEmail) implements Command {

        /** A change is decided on who holds the new address, and on the participant. */
        public record Target(UUID participant, String newEmail) {}

        @TargetEntityId
        public Target target() {
            return new Target(participant, newEmail);
        }
    }

    record DepositMoney(@TargetEntityId UUID participant, long amount) implements Command {
        public DepositMoney {
            requirePositive(amount);
        }
    }

    record RegisterItem(UUID item, @TargetEntityId UUID owner, String name) implements Command {}

    record OpenAuction(
            UUID auction, @TargetEntityId UUID item, UUID seller, long minimumPrice, Instant closesAt)
            implements Command {
        public OpenAuction {
            requirePositive(minimumPrice);
        }
    }

    record PlaceBid(UUID auction, UUID bidder, long amount) implements Command {
        public PlaceBid {
            requirePositive(amount);
        }

        /** A bid is decided on its auction and its bidder together. */
        public record Target(UUID auction, UUID bidder) {}

        @TargetEntityId
        public Target target() {
            return new Target(auction, bidder);
        }
    }

    record SettleAuction(@TargetEntityId UUID auction) implements Command {}

    private static void requirePositive(long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("an amount must be more than zero, not " + amount);
        }
    }
}
