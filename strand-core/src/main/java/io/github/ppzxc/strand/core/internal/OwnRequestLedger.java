package io.github.ppzxc.strand.core.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.OptionalLong;
import java.util.TreeSet;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class OwnRequestLedger {

    private static final byte[] NO_BODY = new byte[0];

    private static final Comparator<Record> EXPIRY_ORDER = (a, b) -> {
        final boolean aQueued = a.state == RequestState.QUEUED_WITHOUT_NUMBER;
        if (aQueued != (b.state == RequestState.QUEUED_WITHOUT_NUMBER)) {
            return aQueued ? -1 : 1;
        }
        return aQueued ? Long.compare(a.ticket, b.ticket) : Long.compare(a.streamId, b.streamId);
    };

    private final Outbox outbox;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ledger needs insertion-order iteration and runs on its serialized endpoint command stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, Record> byStream = new LinkedHashMap<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ledger is connection-owned and accessed on its serialized endpoint command stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, Record> byTicket = new HashMap<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ledger is connection-owned and accessed on its serialized endpoint command stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, Record> queued = new HashMap<>();

    private final NavigableSet<Expiry> expirations = new TreeSet<>();
    private final int ownParity;
    private @Nullable Record firstQueued;
    private @Nullable Record lastQueued;
    private @Nullable Record lastUnwritten;
    private long highestWrittenId;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ledger is connection-owned and accessed on its serialized endpoint command stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Outbox.QueueNode, Long> writingStreams = new HashMap<>();

    private long ticketSequence;
    private long nextStreamId;
    private long peerStreamLimit = HelloParams.DEFAULT_MAX_CONCURRENT_STREAMS;
    private boolean closing;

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

        private final @Nullable Expiry expiry;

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

        private RequestState requestState() {
            return state;
        }

        private void setRequestState(final RequestState value) {
            state = value;
        }

        private byte @Nullable [] requestPayload() {
            return payload;
        }

        private void clearRequestPayload() {
            payload = null;
        }

        private Outbox.@Nullable QueueNode outboxNode() {
            return node;
        }

        private void setOutboxNode(final Outbox.@Nullable QueueNode value) {
            node = value;
        }

        private @Nullable Record queuedPrevious() {
            return prevQueued;
        }

        private void setQueuedPrevious(final @Nullable Record value) {
            prevQueued = value;
        }

        private @Nullable Record queuedNext() {
            return nextQueued;
        }

        private void setQueuedNext(final @Nullable Record value) {
            nextQueued = value;
        }

        private @Nullable Record unwrittenPrevious() {
            return prevUnwritten;
        }

        private void setUnwrittenPrevious(final @Nullable Record value) {
            prevUnwritten = value;
        }

        private @Nullable Record unwrittenNext() {
            return nextUnwritten;
        }

        private void setUnwrittenNext(final @Nullable Record value) {
            nextUnwritten = value;
        }
    }

    private static final class Expiry implements Comparable<Expiry> {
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

    long issueTicket() {
        final long ticket = ticketSequence;
        ticketSequence++;
        return ticket;
    }

    Admission open(final int type, final byte[] payload, final @Nullable Long deadlineAt, final long peerMaxFrameSize) {
        return open(type, payload, deadlineAt, peerMaxFrameSize, NO_BODY);
    }

    Admission open(
            final int type,
            final byte[] payload,
            final @Nullable Long deadlineAt,
            final long peerMaxFrameSize,
            final byte[] extensions) {
        final Record record = new Record(ticketSequence, type, extensions, null, deadlineAt);
        final Admission admission = number(record, payload, peerMaxFrameSize);
        if (admission != Admission.OVERSIZE) {
            ticketSequence++;
        }
        if (admission == Admission.ADMITTED && record.expiry != null) {
            expirations.add(record.expiry);
        }
        return admission;
    }

    long queue(final int type, final byte[] payload, final @Nullable Long deadlineAt) {
        return queue(type, payload, deadlineAt, NO_BODY);
    }

    long queue(final int type, final byte[] payload, final @Nullable Long deadlineAt, final byte[] extensions) {
        final long ticket = ticketSequence;
        ticketSequence++;
        final Record record = new Record(ticket, type, extensions.clone(), payload.clone(), deadlineAt);
        queued.put(record.ticket, record);
        record.setQueuedPrevious(lastQueued);
        if (lastQueued == null) {
            firstQueued = record;
        } else {
            lastQueued.setQueuedNext(record);
        }
        lastQueued = record;
        if (record.expiry != null) {
            expirations.add(record.expiry);
        }
        return record.ticket;
    }

    Admission openQueued(final long beforeTicket, final long peerMaxFrameSize) {
        final Record record = firstQueued;
        Admission admission = Admission.NONE;
        if (record != null && record.ticket < beforeTicket) {
            final byte[] payload = record.requestPayload();
            if (payload == null) {
                throw new IllegalStateException("번호 없는 요청에 본문이 없다: 번호표 " + record.ticket);
            }
            unqueue(record);
            admission = number(record, payload, peerMaxFrameSize);
            if (admission != Admission.ADMITTED && record.expiry != null) {
                expirations.remove(record.expiry);
            }
        }
        return admission;
    }

    private Admission number(final Record record, final byte[] payload, final long peerMaxFrameSize) {
        final Admission admission;
        if (closing) {
            admission = Admission.CLOSING;
        } else if (Frames.isValidStreamId(nextStreamId)) {
            if (byStream.size() < peerStreamLimit) {
                final long streamId = nextStreamId;
                final byte[] frame = Frames.request(record.type, streamId, payload, record.extensions);
                if (frame.length <= peerMaxFrameSize) {
                    nextStreamId += 2;
                    record.streamId = streamId;
                    record.setRequestState(RequestState.NUMBERED_UNWRITTEN);
                    record.clearRequestPayload();
                    final Outbox.QueueNode node = outbox.addApplication(OutboundMessage.of(frame));
                    record.setOutboxNode(node);
                    node.setLedgerRecord(record);
                    record.linked = true;
                    register(record);
                    admission = Admission.ADMITTED;
                } else {
                    admission = Admission.OVERSIZE;
                }
            } else {
                admission = Admission.STREAM_LIMIT;
            }
        } else {
            admission = Admission.EXHAUSTED;
        }
        return admission;
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    @PolicyException(
            rule = "PMD.CompareObjectsWithEquals",
            reason = "A ledger record owns only its exact queued node; value equality must not transfer ownership.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void onWriteStarted(final Outbox.QueueNode node) {
        final Record record = recordOf(node);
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
        final Record record = recordOf(node);
        if (record != null && record.outboxNode() == node && byStream.get(record.streamId) == record) {
            record.delivered = true;
            record.setOutboxNode(null);
        }
    }

    private static @Nullable Record recordOf(final Outbox.QueueNode node) {
        return node.ledgerRecord();
    }

    long firstQueuedTicket() {
        return firstQueued == null ? -1 : firstQueued.ticket;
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

    OptionalLong nextExpiryAt() {
        OptionalLong expiry = OptionalLong.empty();
        if (!expirations.isEmpty()) {
            expiry = OptionalLong.of(Deadlines.after(expirations.first().deadlineAt));
        }
        return expiry;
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
        final List<Outcome> outcomes = new ArrayList<>(queued.size());
        for (Record record = firstQueued; record != null; record = record.queuedNext()) {
            outcomes.add(new Outcome(record.ticket, 0, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false, false));
            if (record.expiry != null) {
                expirations.remove(record.expiry);
            }
        }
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
        for (Record record = firstQueued; record != null; record = record.queuedNext()) {
            outcomes.add(new Outcome(record.ticket, 0, Status.UNAVAILABLE, endUnfinished(record), false, false));
        }
        byStream.clear();
        byTicket.clear();
        writingStreams.clear();
        clearQueued();
        expirations.clear();
        return outcomes;
    }

    private Outcome abort(final Record record, final int status) {
        unregister(record);
        final Certainty certainty = endUnfinished(record);
        return new Outcome(
                record.ticket,
                record.streamId,
                status,
                certainty,
                certainty == Certainty.UNKNOWN,
                record.requestState() != RequestState.QUEUED_WITHOUT_NUMBER);
    }

    private static Certainty unfinishedCertainty(final Record record) {
        return record.requestState() == RequestState.WRITING_STARTED ? Certainty.UNKNOWN : Certainty.NOT_PROCESSED;
    }

    private Certainty endUnfinished(final Record record) {
        final Certainty certainty = unfinishedCertainty(record);
        unwrite(record);
        return certainty;
    }

    private void register(final Record record) {
        byStream.put(record.streamId, record);
        byTicket.put(record.ticket, record);
        record.setUnwrittenPrevious(lastUnwritten);
        if (lastUnwritten != null) {
            lastUnwritten.setUnwrittenNext(record);
        }
        lastUnwritten = record;
    }

    private void unqueue(final Record record) {
        queued.remove(record.ticket);
        final Record prev = record.queuedPrevious();
        final Record next = record.queuedNext();
        if (prev == null) {
            firstQueued = next;
        } else {
            prev.setQueuedNext(next);
        }
        if (next == null) {
            lastQueued = prev;
        } else {
            next.setQueuedPrevious(prev);
        }
        record.setQueuedPrevious(null);
        record.setQueuedNext(null);
    }

    private void clearQueued() {
        queued.clear();
        firstQueued = null;
        lastQueued = null;
    }

    private void unregister(final Record record) {
        if (record.requestState() == RequestState.QUEUED_WITHOUT_NUMBER) {
            unqueue(record);
        } else {
            byStream.remove(record.streamId);
            byTicket.remove(record.ticket);
        }
        if (record.expiry != null) {
            expirations.remove(record.expiry);
        }
    }

    private void unwrite(final Record record) {
        if (!record.linked) {
            return;
        }
        final Outbox.QueueNode node = record.outboxNode();
        if (node != null) {
            outbox.remove(node);
        }
        record.linked = false;
        final Record prev = record.unwrittenPrevious();
        final Record next = record.unwrittenNext();
        if (prev != null) {
            prev.setUnwrittenNext(next);
        }
        if (next == null) {
            lastUnwritten = prev;
        } else {
            next.setUnwrittenPrevious(prev);
        }
        record.setOutboxNode(null);
        record.setUnwrittenPrevious(null);
        record.setUnwrittenNext(null);
    }
}
