package io.github.ppzxc.strand.core.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Tracks this connection's own requests from queue through response. */
@NullMarked
public final class OwnRequestLedger extends LedgerAdmission {

    private static final Comparator<Record> EXPIRY_ORDER = (a, b) -> {
        final boolean aQueued = a.state == RequestState.QUEUED_WITHOUT_NUMBER;
        if (aQueued != (b.state == RequestState.QUEUED_WITHOUT_NUMBER)) {
            return aQueued ? -1 : 1;
        }
        return aQueued ? Long.compare(a.ticket, b.ticket) : Long.compare(a.streamId, b.streamId);
    };

    enum RequestState {
        @SuppressWarnings("PMD.LongVariable")
        @PolicyException(
                rule = "PMD.LongVariable",
                reason = "Keep the request lifecycle state exact in internal diagnostics and state assertions.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        QUEUED_WITHOUT_NUMBER,

        @SuppressWarnings("PMD.LongVariable")
        @PolicyException(
                rule = "PMD.LongVariable",
                reason = "Keep the request lifecycle state exact in internal diagnostics and state assertions.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        NUMBERED_UNWRITTEN,

        WRITING_STARTED
    }

    enum Admission {
        ADMITTED,

        NONE,

        CLOSING,

        EXHAUSTED,

        STREAM_LIMIT,

        OVERSIZE
    }

    static final class Outcome {

        final long ticket;

        final long streamId;
        final int status;
        final Certainty certainty;

        final byte[] body;

        final boolean resetToSend;

        private final boolean wasNumbered;

        Outcome(
                final long ticket,
                final long streamId,
                final int status,
                final Certainty certainty,
                final boolean resetToSend,
                final boolean numbered) {
            this(ticket, streamId, status, certainty, resetToSend, numbered, NO_BODY);
        }

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason =
                        "The ledger transfers its decoded response snapshot to an internal event; the API result copies it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        Outcome(
                final long ticket,
                final long streamId,
                final int status,
                final Certainty certainty,
                final boolean resetToSend,
                final boolean numbered,
                final byte[] body) {
            this.body = body;
            this.ticket = ticket;
            this.streamId = streamId;
            this.status = status;
            this.certainty = certainty;
            this.resetToSend = resetToSend;
            this.wasNumbered = numbered;
        }

        boolean numbered() {
            return wasNumbered;
        }
    }

    static final class Record {
        final long ticket;
        final int type;

        final byte[] extensions;

        byte @Nullable [] payload;

        private boolean payloadReleased;

        final @Nullable Expiry expiry;

        long streamId;

        RequestState state = RequestState.QUEUED_WITHOUT_NUMBER;

        Outbox.@Nullable QueueNode node;

        @Nullable
        Record prevUnwritten;

        @Nullable
        Record nextUnwritten;

        boolean linked;

        boolean delivered;

        @Nullable
        Record prevQueued;

        @Nullable
        Record nextQueued;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "The ledger clones extensions and payload before constructing this private record.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        Record(
                final long ticket,
                final int type,
                final byte[] extensions,
                final byte @Nullable [] payload,
                final @Nullable Long deadlineAt) {
            this.ticket = ticket;
            this.type = type;
            this.extensions = extensions;
            this.payload = payload;
            this.expiry = deadlineAt == null ? null : new Expiry(deadlineAt, ticket, this);
        }

        RequestState requestState() {
            return state;
        }

        void setRequestState(final RequestState value) {
            state = value;
        }

        byte[] detachPayload() {
            if (payloadReleased || payload == null) {
                throw new IllegalStateException("번호 없는 요청에 본문이 없다: 번호표 " + ticket);
            }
            payloadReleased = true;
            return payload.clone();
        }

        void clearRequestPayload() {
            payloadReleased = true;
        }

        Outbox.@Nullable QueueNode outboxNode() {
            return node;
        }

        void setOutboxNode(final Outbox.@Nullable QueueNode value) {
            node = value;
        }

        @Nullable
        Record queuedPrevious() {
            return prevQueued;
        }

        void setQueuedPrevious(final @Nullable Record value) {
            prevQueued = value;
        }

        @Nullable
        Record queuedNext() {
            return nextQueued;
        }

        void setQueuedNext(final @Nullable Record value) {
            nextQueued = value;
        }

        @Nullable
        Record unwrittenPrevious() {
            return prevUnwritten;
        }

        void setUnwrittenPrevious(final @Nullable Record value) {
            prevUnwritten = value;
        }

        @Nullable
        Record unwrittenNext() {
            return nextUnwritten;
        }

        void setUnwrittenNext(final @Nullable Record value) {
            nextUnwritten = value;
        }
    }

    static final class Expiry implements Comparable<Expiry> {
        final long deadlineAt;
        final long ticket;
        final Record record;

        Expiry(final long deadlineAt, final long ticket, final Record record) {
            this.deadlineAt = deadlineAt;
            this.ticket = ticket;
            this.record = record;
        }

        @Override
        public int compareTo(final Expiry other) {
            final int byDeadline = Long.compare(deadlineAt, other.deadlineAt);
            return byDeadline == 0 ? Long.compare(ticket, other.ticket) : byDeadline;
        }

        @Override
        public boolean equals(final @Nullable Object other) {
            return other instanceof Expiry
                    && deadlineAt == ((Expiry) other).deadlineAt
                    && ticket == ((Expiry) other).ticket;
        }

        @Override
        public int hashCode() {
            int result = Long.hashCode(deadlineAt);
            result = 31 * result + Long.hashCode(ticket);
            return result;
        }
    }

    OwnRequestLedger(final Outbox outbox, final long firstStreamId, final int ownParity) {
        super(outbox, firstStreamId, ownParity);
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    @PolicyException(
            rule = "PMD.CompareObjectsWithEquals",
            reason = "A ledger record owns only its exact queued node; value equality must not transfer ownership.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void onWriteStarted(final Outbox.QueueNode node) {
        final Record record = getRecord(node);
        if (record != null && record.linked && record.outboxNode() == node) {
            record.setOutboxNode(null);
            unwrite(record);
            record.setRequestState(RequestState.WRITING_STARTED);
            record.setOutboxNode(node);
            writingStreams.put(node, record.streamId);
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    @PolicyException(
            rule = "PMD.CompareObjectsWithEquals",
            reason = "Completion must match both the exact queued node and its owning ledger record.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void onWriteCompleted(final Outbox.QueueNode node) {
        final Long streamId = writingStreams.remove(node);
        if (streamId != null) {
            highestWrittenId = Math.max(highestWrittenId, streamId);
        }
        final Record record = getRecord(node);
        if (record != null && record.outboxNode() == node && byStream.get(record.streamId) == record) {
            record.delivered = true;
            record.setOutboxNode(null);
        }
    }

    private static @Nullable Record getRecord(final Outbox.QueueNode node) {
        return node.ledgerRecord();
    }

    @Nullable
    Outcome cancelStream(final long streamId, final int status) {
        final Record record = byStream.get(streamId);
        return record == null ? null : abort(record, status);
    }

    @Nullable
    Outcome cancelTicket(final long ticket) {
        Record record = queued.get(ticket);
        if (record == null) {
            record = byTicket.get(ticket);
        }
        return record == null ? null : abort(record, Status.CANCELLED);
    }

    boolean expire(final long now, final Consumer<Outcome> sink) {
        boolean endedNumbered = false;
        if (!expirations.isEmpty() && now > expirations.first().deadlineAt) {
            final List<Record> expired = new ArrayList<>();
            while (!expirations.isEmpty() && now > expirations.first().deadlineAt) {
                expired.add(expirations.pollFirst().record);
            }
            Collections.sort(expired, EXPIRY_ORDER);
            for (final Record record : expired) {
                endedNumbered |= record.requestState() != RequestState.QUEUED_WITHOUT_NUMBER;
                sink.accept(abort(record, Status.DEADLINE_EXCEEDED));
            }
        }
        return endedNumbered;
    }

    @Nullable
    Outcome onResponse(final long streamId, final int responseType, final int rawStatus, final byte[] body) {
        final Record record = byStream.get(streamId);
        Outcome outcome = null;
        if (record != null && record.delivered) {
            final boolean typeMatches = responseType == record.type;
            final int status = typeMatches ? Status.normalize(rawStatus) : Event.RESPONSE_MISMATCH;
            unregister(record);
            unwrite(record);
            outcome = new Outcome(
                    record.ticket, streamId, status, Certainty.RESPONSE, false, true, typeMatches ? body : NO_BODY);
        }
        return outcome;
    }

    @Nullable
    Outcome onReset(final long streamId, final long errorCode) {
        final Record record = byStream.get(streamId);
        Outcome outcome = null;
        if (record != null && record.delivered) {
            unregister(record);
            unwrite(record);
            final Certainty certainty = errorCode == ErrorCode.REFUSED ? Certainty.NOT_PROCESSED : Certainty.UNKNOWN;
            outcome = new Outcome(record.ticket, streamId, Status.forReset(errorCode), certainty, false, true);
        }
        return outcome;
    }

    List<Outcome> endAfter(final long lastStreamId) {
        final List<Record> ended = new ArrayList<>();
        for (final Record record : byStream.values()) {
            if (record.streamId > lastStreamId) {
                ended.add(record);
            }
        }
        final List<Outcome> outcomes = new ArrayList<>(ended.size());
        for (final Record record : ended) {
            unregister(record);
            unwrite(record);
            outcomes.add(new Outcome(
                    record.ticket, record.streamId, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false, true));
        }
        return outcomes;
    }

    List<Outcome> onClosing() {
        closing = true;
        final List<Outcome> outcomes = new ArrayList<>();
        queuedEnds.walk(record -> {
            outcomes.add(new Outcome(record.ticket, 0, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false, false));
            if (record.expiry != null) {
                expirations.remove(record.expiry);
            }
        });
        clearQueued();
        return outcomes;
    }

    List<Outcome> onTransportClosed(final boolean transportBroken) {
        final List<Outcome> outcomes = new ArrayList<>(byStream.size() + queued.size());
        for (final Record record : byStream.values()) {
            final boolean handedOff =
                    record.delivered || (!transportBroken && record.requestState() == RequestState.WRITING_STARTED);
            final Certainty certainty = handedOff ? Certainty.UNKNOWN : Certainty.NOT_PROCESSED;
            unwrite(record);
            outcomes.add(new Outcome(record.ticket, record.streamId, Status.UNAVAILABLE, certainty, false, true));
        }
        queuedEnds.walk(record ->
                outcomes.add(new Outcome(record.ticket, 0, Status.UNAVAILABLE, endUnfinished(record), false, false)));
        byStream.clear();
        byTicket.clear();
        writingStreams.clear();
        clearQueued();
        expirations.clear();
        return outcomes;
    }
}
