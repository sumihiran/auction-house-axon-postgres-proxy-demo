/*
 * Copyright (c) 2010-2026. Axon Framework
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Changed for the auction house: adapted from appendEvents and the append transaction of
 * org.axonframework.axonserver.connector.event.AxonServerEventStorageEngine 5.0.5, which report
 * every failed commit as a conflict.
 */
package me.sumihiran.auctionhouse.server;

import io.axoniq.axonserver.connector.AxonServerConnection;
import io.axoniq.axonserver.connector.event.DcbEventChannel.AppendEventsTransaction;
import io.axoniq.axonserver.grpc.event.dcb.AppendEventsResponse;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.axonframework.axonserver.connector.event.AxonServerEventStorageEngine;
import org.axonframework.axonserver.connector.event.ConditionConverter;
import org.axonframework.axonserver.connector.event.TaggedEventConverter;
import org.axonframework.eventsourcing.eventstore.AppendCondition;
import org.axonframework.eventsourcing.eventstore.AppendEventsTransactionRejectedException;
import org.axonframework.eventsourcing.eventstore.ConsistencyMarker;
import org.axonframework.eventsourcing.eventstore.EmptyAppendTransaction;
import org.axonframework.eventsourcing.eventstore.GlobalIndexConsistencyMarker;
import org.axonframework.eventsourcing.eventstore.TaggedEventMessage;
import org.axonframework.messaging.core.unitofwork.ProcessingContext;
import org.axonframework.messaging.eventhandling.conversion.EventConverter;

/**
 * Extension of the framework's storage engine that reports a commit as a conflict only if the
 * server says it is one.
 *
 * <p>After any other failure, such as a lost connection, the events may or may not be stored. A
 * caller has to be able to tell the two apart before trying again.
 */
final class ConflictAwareStorageEngine extends AxonServerEventStorageEngine {

    /**
     * The start of the description of a conflict. The error code doesn't identify one, because it
     * is the code for failures in general.
     */
    private static final String CONFLICT = "io.axoniq.axonserver.eventstore.api.ConsistencyConditionException";

    private final AxonServerConnection connection;
    private final TaggedEventConverter converter;

    ConflictAwareStorageEngine(AxonServerConnection connection, EventConverter converter) {
        super(connection, converter);
        this.connection = connection;
        this.converter = new TaggedEventConverter(converter);
    }

    @Override
    public CompletableFuture<AppendTransaction<?>> appendEvents(
            AppendCondition condition, ProcessingContext context, List<TaggedEventMessage<?>> events) {
        if (events.isEmpty()) {
            return CompletableFuture.completedFuture(EmptyAppendTransaction.INSTANCE);
        }
        var transaction = connection.dcbEventChannel()
                .startTransaction(ConditionConverter.convertAppendCondition(condition));
        events.stream().map(converter::convertTaggedEventMessage).forEach(transaction::append);
        return CompletableFuture.completedFuture(new Transaction(transaction));
    }

    private static boolean isConflict(Throwable failure) {
        return failure instanceof StatusRuntimeException refused
                && refused.getStatus().getCode() == Status.Code.CANCELLED
                && refused.getStatus().getDescription() != null
                && refused.getStatus().getDescription().startsWith(CONFLICT);
    }

    private record Transaction(AppendEventsTransaction transaction) implements AppendTransaction<AppendEventsResponse> {

        @Override
        public CompletableFuture<AppendEventsResponse> commit() {
            return transaction.commit().exceptionallyCompose(failure -> CompletableFuture.failedFuture(
                    isConflict(failure) ? new AppendEventsTransactionRejectedException(failure.getMessage()) : failure));
        }

        @Override
        public CompletableFuture<ConsistencyMarker> afterCommit(AppendEventsResponse response) {
            return CompletableFuture.completedFuture(new GlobalIndexConsistencyMarker(response.getConsistencyMarker()));
        }

        @Override
        public void rollback() {
            transaction.rollback();
        }
    }
}
