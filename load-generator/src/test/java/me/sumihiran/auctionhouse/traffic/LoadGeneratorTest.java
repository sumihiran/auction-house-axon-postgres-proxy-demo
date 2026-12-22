package me.sumihiran.auctionhouse.traffic;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import me.sumihiran.auctionhouse.TestServer;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.rules.DomainEvent.ParticipantRegistered;
import me.sumihiran.auctionhouse.store.EventLog;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link LoadGenerator}.
 */
class LoadGeneratorTest {

    /**
     * An auction house that is open while the store is filled settles the auctions of the history
     * too early.
     */
    @Test
    void refuses_a_store_that_something_else_wrote_to() {
        try (var log = new EventLog(TestServer.address())) {
            var history = new ArrayList<DomainEvent>();
            log.read(history::add);
            var ours = newParticipant();
            log.append(List.of(ours));
            history.add(ours);

            assertDoesNotThrow(() -> LoadGenerator.requireOnly(log, history));
            log.append(List.of(newParticipant()));

            assertThrows(IllegalStateException.class, () -> LoadGenerator.requireOnly(log, history));
        }
    }

    private static DomainEvent newParticipant() {
        var id = UUID.randomUUID();
        return new ParticipantRegistered(id, id + "@example.com");
    }
}
