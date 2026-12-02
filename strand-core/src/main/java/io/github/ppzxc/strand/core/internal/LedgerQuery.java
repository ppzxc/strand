package io.github.ppzxc.strand.core.internal;

import io.github.ppzxc.strand.core.internal.OwnRequestLedger.Expiry;
import io.github.ppzxc.strand.core.internal.OwnRequestLedger.Record;
import io.github.ppzxc.strand.core.internal.OwnRequestLedger.RequestState;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NavigableSet;
import java.util.OptionalLong;
import java.util.TreeSet;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Indexes and read-only views of one connection's own requests. */
@NullMarked
class LedgerQuery {

    static final byte[] NO_BODY = new byte[0];

    final Outbox outbox;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ledger needs insertion-order iteration and runs on its serialized endpoint command stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final Map<Long, Record> byStream = new LinkedHashMap<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ledger is connection-owned and accessed on its serialized endpoint command stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final Map<Long, Record> byTicket = new HashMap<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ledger is connection-owned and accessed on its serialized endpoint command stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final Map<Long, Record> queued = new HashMap<>();

    final NavigableSet<Expiry> expirations = new TreeSet<>();

    final int ownParity;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ledger is connection-owned and accessed on its serialized endpoint command stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final Map<Outbox.QueueNode, Long> writingStreams = new HashMap<>();

    QueueEnds queuedEnds = new QueueEnds();

    @Nullable
    Record lastUnwritten;

    long highestWrittenId;

    long ticketSequence;

    long nextStreamId;

    long peerStreamLimit = HelloParams.DEFAULT_MAX_CONCURRENT_STREAMS;

    boolean closing;

    static final class QueueEnds {

        @Nullable
        Record first;

        @Nullable
        Record last;

        QueueEnds() {
            last = first;
        }

        void append(final Record record) {
            record.setQueuedPrevious(last);
            if (last == null) {
                first = record;
            } else {
                last.setQueuedNext(record);
            }
            last = record;
        }

        void unlink(final Record record) {
            final Record prev = record.queuedPrevious();
            final Record next = record.queuedNext();
            if (prev == null) {
                first = next;
            } else {
                prev.setQueuedNext(next);
            }
            if (next == null) {
                last = prev;
            } else {
                next.setQueuedPrevious(prev);
            }
            record.setQueuedPrevious(null);
            record.setQueuedNext(null);
        }

        @Nullable
        Record headBefore(final long beforeTicket) {
            Record head = null;
            if (first != null && first.ticket < beforeTicket) {
                head = first;
            }
            return head;
        }

        long firstTicket() {
            return first == null ? -1 : first.ticket;
        }

        void walk(final Consumer<Record> sink) {
            for (Record record = first; record != null; record = record.queuedNext()) {
                sink.accept(record);
            }
        }
    }

    LedgerQuery(final Outbox outbox, final long firstStreamId, final int ownParity) {
        this.outbox = outbox;
        this.nextStreamId = firstStreamId;
        this.ownParity = ownParity;
    }

    void setPeerMaxConcurrentStreams(final long streamLimit) {
        this.peerStreamLimit = streamLimit;
    }

    long peerMaxConcurrentStreams() {
        return peerStreamLimit;
    }

    boolean isOwnSpace(final long streamId) {
        return (streamId & 1) == ownParity;
    }

    long nextTicket() {
        return ticketSequence;
    }

    long firstQueuedTicket() {
        return queuedEnds.firstTicket();
    }

    @Nullable
    RequestState stateOfTicket(final long ticket) {
        RequestState state = null;
        if (queued.containsKey(ticket)) {
            state = RequestState.QUEUED_WITHOUT_NUMBER;
        } else {
            final Record record = byTicket.get(ticket);
            if (record != null) {
                state = record.requestState();
            }
        }
        return state;
    }

    @Nullable
    RequestState stateOfStream(final long streamId) {
        final Record record = byStream.get(streamId);
        return record == null ? null : record.requestState();
    }

    @Nullable
    Long streamIdOf(final long ticket) {
        final Record record = byTicket.get(ticket);
        return record == null ? null : record.streamId;
    }

    int queuedCount() {
        return queued.size();
    }

    int openCount() {
        return byStream.size();
    }

    long highestWrittenStreamId() {
        return highestWrittenId;
    }

    Outbox.@Nullable QueueNode lastUnwrittenNode() {
        return lastUnwritten == null ? null : lastUnwritten.outboxNode();
    }

    OptionalLong getNextExpiryAt() {
        return expirations.isEmpty()
                ? OptionalLong.empty()
                : OptionalLong.of(Deadlines.after(expirations.first().deadlineAt));
    }
}
