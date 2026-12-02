package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason =
                "This model-based test manipulates its private reference-model records to compare generated event sequences; no production object boundary is crossed.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
abstract class OwnRequestLedgerPart0 {

    static final int TYPE = 0x0100;
    static final int SUCCESS_STATUS = 0;
    static final long MAX_FRAME = HelloParams.DEFAULT_MAX_FRAME_SIZE;
    static final String TICKET_CONTEXT = "ticket %d %s";

    final Outbox outbox = new Outbox();
    final OwnRequestLedger ledger = new OwnRequestLedger(outbox, 1, 1);

    enum Phase {
        QUEUED,
        UNWRITTEN,
        WRITTEN
    }

    static final class RequestModel {
        final long ticket;
        final @Nullable Long deadlineAt;
        Phase phase = Phase.QUEUED;
        long streamId;

        RequestModel(final long ticket, final @Nullable Long deadlineAt) {
            this.ticket = ticket;
            this.deadlineAt = deadlineAt;
        }
    }

    static final class Model {
        static final RequestModel ABSENT_REQUEST = new RequestModel(-1, null);

        final List<RequestModel> byTicket = new ArrayList<>();
        long nextTicket;
        long nextStream;
        long now;
        boolean gate;
        boolean closing;
        final long maxConcurrent;

        Model(final long firstStream, final long maxConcurrent) {
            this.nextStream = firstStream;
            this.maxConcurrent = maxConcurrent;
        }

        int numbered() {
            int count = 0;
            for (final RequestModel request : byTicket) {
                if (request != ABSENT_REQUEST && request.phase != Phase.QUEUED) {
                    count++;
                }
            }
            return count;
        }

        List<RequestModel> numberedInStreamOrder() {
            final List<RequestModel> list = new ArrayList<>();
            for (final RequestModel request : byTicket) {
                if (request != ABSENT_REQUEST && request.phase != Phase.QUEUED) {
                    list.add(request);
                }
            }
            list.sort(Comparator.comparingLong(request -> request.streamId));
            return list;
        }

        List<RequestModel> queuedInTicketOrder() {
            final List<RequestModel> list = new ArrayList<>();
            for (final RequestModel request : byTicket) {
                if (request != ABSENT_REQUEST && request.phase == Phase.QUEUED) {
                    list.add(request);
                }
            }
            return list;
        }

        void recordTicket(final RequestModel request) {
            byTicket.add(request);
            nextTicket++;
        }

        RequestModel removeTicket(final long ticket) {
            RequestModel request = ABSENT_REQUEST;
            if (ticket >= 0 && ticket < byTicket.size()) {
                final int index = (int) ticket;
                request = byTicket.get(index);
                byTicket.set(index, ABSENT_REQUEST);
            }
            return request;
        }

        OwnRequestLedger.Admission admission() {
            final OwnRequestLedger.Admission admission;
            if (closing) {
                admission = OwnRequestLedger.Admission.CLOSING;
            } else if (numbered() >= maxConcurrent) {
                admission = OwnRequestLedger.Admission.STREAM_LIMIT;
            } else {
                admission = OwnRequestLedger.Admission.ADMITTED;
            }
            return admission;
        }

        static Certainty unfinished(final RequestModel request) {
            return request.phase == Phase.WRITTEN ? Certainty.UNKNOWN : Certainty.NOT_PROCESSED;
        }
    }

    static List<OwnRequestLedger.Outcome> expire(final OwnRequestLedger target, final long now) {
        final List<OwnRequestLedger.Outcome> ended = new ArrayList<>();
        target.expire(now, ended::add);
        return ended;
    }

    void accept(final long streamId, final long ticket) {
        accept(streamId, ticket, null);
    }

    void accept(final long streamId, final long ticket, final @Nullable Long deadlineAt) {
        assertThat(ledger.nextTicket()).isEqualTo(ticket);
        assertThat(ledger.open(TYPE, new byte[0], deadlineAt, MAX_FRAME))
                .isEqualTo(OwnRequestLedger.Admission.ADMITTED);
        assertThat(ledger.streamIdOf(ticket)).isEqualTo(streamId);
    }

    static boolean matchesEnded(
            final OwnRequestLedger.Outcome outcome,
            final long streamId,
            final int status,
            final Certainty certainty,
            final boolean reset) {
        return outcome.streamId == streamId
                && outcome.status == status
                && outcome.certainty == certainty
                && outcome.resetToSend == reset;
    }

    static void verifyEnded(
            final OwnRequestLedger.Outcome outcome,
            final long streamId,
            final int status,
            final Certainty certainty,
            final boolean reset) {
        assertThat(matchesEnded(outcome, streamId, status, certainty, reset)).isTrue();
    }

    static void assertOutcome(
            final OwnRequestLedger.Outcome actual,
            final RequestModel expected,
            final int status,
            final Certainty certainty) {
        assertThat(actual).isNotNull();
        assertThat(actual.streamId).isEqualTo(expected.streamId);
        assertThat(actual.status).isEqualTo(status);
        assertThat(actual.certainty).isEqualTo(certainty);
        assertThat(actual.resetToSend).isEqualTo(certainty == Certainty.UNKNOWN && status != Status.UNAVAILABLE);
    }

    static void number(final Model model, final RequestModel request) {
        request.phase = Phase.UNWRITTEN;
        request.streamId = model.nextStream;
        model.nextStream += 2;
    }

    static void submit(final OwnRequestLedger ledger, final Model model, final Random random, final String context) {
        final long ticket = model.nextTicket;
        assertThat(ledger.nextTicket()).as(context).isEqualTo(ticket);
        final Long deadline = random.nextBoolean() ? model.now + 1 + random.nextInt(5) : null;
        final byte[] payload = new byte[random.nextInt(3)];
        if (!model.gate) {
            assertThat(ledger.queue(TYPE, payload, deadline)).as(context).isEqualTo(ticket);
            model.recordTicket(new RequestModel(ticket, deadline));
            return;
        }
        final OwnRequestLedger.Admission expected = model.admission();
        assertThat(ledger.open(TYPE, payload, deadline, MAX_FRAME)).as(context).isEqualTo(expected);
        if (expected == OwnRequestLedger.Admission.ADMITTED) {
            final RequestModel request = new RequestModel(ticket, deadline);
            model.recordTicket(request);
            number(model, request);
        } else {
            model.recordTicket(Model.ABSENT_REQUEST);
        }
    }

    abstract boolean isOwnRequestLedgerPart0();
}
