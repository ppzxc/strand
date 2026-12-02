package io.github.ppzxc.strand.core.internal;

import io.github.ppzxc.strand.core.internal.OwnRequestLedger.Outcome;
import io.github.ppzxc.strand.core.internal.OwnRequestLedger.Record;
import io.github.ppzxc.strand.core.internal.OwnRequestLedger.RequestState;
import org.jspecify.annotations.NullMarked;

/** Link, registration, and abort steps for own requests. */
@NullMarked
class LedgerLinks extends LedgerQuery {

    LedgerLinks(final Outbox outbox, final long firstStreamId, final int ownParity) {
        super(outbox, firstStreamId, ownParity);
    }

    long issueTicket() {
        final long ticket = ticketSequence;
        ticketSequence++;
        return ticket;
    }

    void register(final Record record) {
        byStream.put(record.streamId, record);
        byTicket.put(record.ticket, record);
        record.setUnwrittenPrevious(lastUnwritten);
        if (lastUnwritten != null) {
            lastUnwritten.setUnwrittenNext(record);
        }
        lastUnwritten = record;
    }

    void unqueue(final Record record) {
        queued.remove(record.ticket);
        queuedEnds.unlink(record);
    }

    void clearQueued() {
        queued.clear();
        queuedEnds = new QueueEnds();
    }

    void unregister(final Record record) {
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

    void unwrite(final Record record) {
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

    private static Certainty unfinishedCertainty(final Record record) {
        return record.requestState() == RequestState.WRITING_STARTED ? Certainty.UNKNOWN : Certainty.NOT_PROCESSED;
    }

    Certainty endUnfinished(final Record record) {
        final Certainty certainty = unfinishedCertainty(record);
        unwrite(record);
        return certainty;
    }

    Outcome abort(final Record record, final int status) {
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
}
