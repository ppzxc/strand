package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LawOfDemeter")
final class OwnRequestLedgerModel {

    static final String TICKET_CONTEXT = "ticket %d %s";

    private OwnRequestLedgerModel() {}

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

    static void number(final Model model, final RequestModel request) {
        request.phase = Phase.UNWRITTEN;
        request.streamId = model.nextStream;
        model.nextStream += 2;
    }

    static void assertOutcome(
            final OwnRequestLedger.Outcome actual,
            final RequestModel expected,
            final int status,
            final Certainty certainty) {
        assertThat(actual.streamId).isEqualTo(expected.streamId);
        assertThat(actual.status).isEqualTo(status);
        assertThat(actual.certainty).isEqualTo(certainty);
        assertThat(actual.resetToSend).isEqualTo(certainty == Certainty.UNKNOWN && status != Status.UNAVAILABLE);
    }

    static void assertInSync(final OwnRequestLedger ledger, final Model model, final String context) {
        assertThat(ledger.openCount()).as(context).isEqualTo(model.numbered());
        for (long t = 0; t < model.nextTicket; t++) {
            final RequestModel request = model.byTicket.get((int) t);
            if (request == Model.ABSENT_REQUEST) {
                assertThat(ledger.stateOfTicket(t))
                        .as(TICKET_CONTEXT, t, context)
                        .isNull();
                assertThat(ledger.streamIdOf(t)).as(TICKET_CONTEXT, t, context).isNull();
                continue;
            }
            final OwnRequestLedger.RequestState state = request.phase == Phase.QUEUED
                    ? OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER
                    : request.phase == Phase.UNWRITTEN
                            ? OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN
                            : OwnRequestLedger.RequestState.WRITING_STARTED;
            assertThat(ledger.stateOfTicket(t)).as(TICKET_CONTEXT, t, context).isEqualTo(state);
            if (request.phase == Phase.QUEUED) {
                assertThat(ledger.streamIdOf(t)).as(TICKET_CONTEXT, t, context).isNull();
            } else {
                assertThat(ledger.streamIdOf(t)).as(TICKET_CONTEXT, t, context).isEqualTo(request.streamId);
                assertThat(ledger.stateOfStream(request.streamId)).as(context).isEqualTo(state);
            }
        }
    }
}
