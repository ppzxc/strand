package io.github.ppzxc.strand.core.internal;

import io.github.ppzxc.strand.core.internal.OwnRequestLedger.Admission;
import io.github.ppzxc.strand.core.internal.OwnRequestLedger.Record;
import io.github.ppzxc.strand.core.internal.OwnRequestLedger.RequestState;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Numbering and queue admission for own requests. */
@NullMarked
class LedgerAdmission extends LedgerLinks {

    LedgerAdmission(final Outbox outbox, final long firstStreamId, final int ownParity) {
        super(outbox, firstStreamId, ownParity);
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
        queuedEnds.append(record);
        if (record.expiry != null) {
            expirations.add(record.expiry);
        }
        return record.ticket;
    }

    Admission openQueued(final long beforeTicket, final long peerMaxFrameSize) {
        final Record record = queuedEnds.headBefore(beforeTicket);
        return record == null ? Admission.NONE : admitQueued(record, peerMaxFrameSize);
    }

    private Admission admitQueued(final Record record, final long peerMaxFrameSize) {
        final byte[] payload = record.detachPayload();
        unqueue(record);
        final Admission admission = number(record, payload, peerMaxFrameSize);
        if (admission != Admission.ADMITTED && record.expiry != null) {
            expirations.remove(record.expiry);
        }
        return admission;
    }

    private Admission number(final Record record, final byte[] payload, final long peerMaxFrameSize) {
        final Admission admission;
        if (closing) {
            admission = Admission.CLOSING;
        } else if (Frames.isValidStreamId(nextStreamId)) {
            admission = numberWithinLimit(record, payload, peerMaxFrameSize);
        } else {
            admission = Admission.EXHAUSTED;
        }
        return admission;
    }

    private Admission numberWithinLimit(final Record record, final byte[] payload, final long peerMaxFrameSize) {
        final Admission admission;
        if (byStream.size() < peerStreamLimit) {
            admission = numberFrame(record, payload, peerMaxFrameSize);
        } else {
            admission = Admission.STREAM_LIMIT;
        }
        return admission;
    }

    private Admission numberFrame(final Record record, final byte[] payload, final long peerMaxFrameSize) {
        final long streamId = nextStreamId;
        final byte[] frame = Frames.request(record.type, streamId, payload, record.extensions);
        final Admission admission;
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
        return admission;
    }
}
