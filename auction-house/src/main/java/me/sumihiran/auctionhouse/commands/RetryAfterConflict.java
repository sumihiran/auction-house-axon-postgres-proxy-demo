package me.sumihiran.auctionhouse.commands;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import org.axonframework.common.infra.ComponentDescriptor;
import org.axonframework.eventsourcing.eventstore.AppendEventsTransactionRejectedException;
import org.axonframework.messaging.core.Message;
import org.axonframework.messaging.core.retry.RetryPolicy;

/**
 * {@link RetryPolicy} that has a command decided again if events it depends on were stored in the
 * meantime.
 *
 * <p>Allows up to five retries. The wait before each is random, so that commands in conflict don't
 * meet again.
 *
 * <p>Doesn't retry after any other failure: the command's events may be stored already, and a
 * second attempt could store them twice.
 */
public final class RetryAfterConflict implements RetryPolicy {

    private static final int MAX_RETRIES = 5;
    private static final int MAX_WAIT_MILLIS = 20;

    private final LongAdder conflicts = new LongAdder();

    /**
     * Return the number of attempts that met a conflict so far.
     */
    public long conflicts() {
        return conflicts.sum();
    }

    @Override
    public Outcome defineFor(Message command, Throwable failure, List<Class<? extends Throwable>[]> previousFailures) {
        if (!(failure instanceof AppendEventsTransactionRejectedException)) {
            return Outcome.doNotReschedule();
        }
        conflicts.increment();
        if (previousFailures.size() >= MAX_RETRIES) {
            return Outcome.doNotReschedule();
        }
        return Outcome.rescheduleIn(1 + ThreadLocalRandom.current().nextInt(MAX_WAIT_MILLIS), TimeUnit.MILLISECONDS);
    }

    @Override
    public void describeTo(ComponentDescriptor descriptor) {
        descriptor.describeProperty("maxRetries", MAX_RETRIES);
        descriptor.describeProperty("maxWaitMillis", MAX_WAIT_MILLIS);
    }
}
