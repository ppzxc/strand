package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason =
                "This model-based test manipulates its private reference-model records to compare generated event sequences; no production object boundary is crossed.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
abstract class OwnRequestLedgerPart1 extends OwnRequestLedgerPart0 {

    static void openQueued(final OwnRequestLedger ledger, final Model model, final long before, final String context) {
        while (true) {
            final List<RequestModel> queued = model.queuedInTicketOrder();
            final RequestModel head = queued.isEmpty() ? null : queued.get(0);
            final OwnRequestLedger.Admission actual = ledger.openQueued(before, MAX_FRAME);
            if (head == null || head.ticket >= before) {
                assertThat(actual).as(context).isEqualTo(OwnRequestLedger.Admission.NONE);
                return;
            }
            final OwnRequestLedger.Admission expected = model.admission();
            assertThat(actual).as(context).isEqualTo(expected);
            if (expected == OwnRequestLedger.Admission.ADMITTED) {
                number(model, head);
            } else {
                model.removeTicket(head.ticket);
            }
        }
    }

    static void cancelTicket(
            final OwnRequestLedger ledger, final Model model, final long ticket, final String context) {
        final OwnRequestLedger.Outcome actual = ledger.cancelTicket(ticket);
        final RequestModel request = model.removeTicket(ticket);
        if (request == Model.ABSENT_REQUEST) {
            assertThat(actual).as(context).isNull();
            return;
        }
        assertOutcome(actual, request, Status.CANCELLED, Model.unfinished(request));
    }

    static void cancelStream(
            final OwnRequestLedger ledger, final Model model, final long streamId, final String context) {
        final OwnRequestLedger.Outcome actual = ledger.cancelStream(streamId, Status.CANCELLED);
        final RequestModel request = model.numberedInStreamOrder().stream()
                .filter(x -> x.streamId == streamId)
                .findFirst()
                .orElse(null);
        if (request == null) {
            assertThat(actual).as(context).isNull();
            return;
        }
        model.removeTicket(request.ticket);
        assertOutcome(actual, request, Status.CANCELLED, Model.unfinished(request));
    }

    static void respondOrReset(
            final OwnRequestLedger ledger,
            final Model model,
            final long streamId,
            final boolean response,
            final String context) {
        final OwnRequestLedger.Outcome actual = response
                ? ledger.onResponse(streamId, TYPE, SUCCESS_STATUS, new byte[0])
                : ledger.onReset(streamId, ErrorCode.CANCEL);
        final RequestModel request = model.numberedInStreamOrder().stream()
                .filter(x -> x.streamId == streamId)
                .findFirst()
                .orElse(null);
        if (request == null || request.phase == Phase.UNWRITTEN) {

            assertThat(actual).as(context).isNull();
            return;
        }
        model.removeTicket(request.ticket);
        assertThat(actual.streamId).as(context).isEqualTo(streamId);
        assertThat(actual.certainty).as(context).isEqualTo(response ? Certainty.RESPONSE : Certainty.UNKNOWN);
        assertThat(actual.resetToSend).isFalse();
    }

    static void advance(final OwnRequestLedger ledger, final Model model, final int elapsedMs, final String context) {
        model.now += elapsedMs;
        final List<RequestModel> due = new ArrayList<>(model.queuedInTicketOrder());
        due.removeIf(request -> request.deadlineAt == null || model.now <= request.deadlineAt);
        final List<RequestModel> dueNumbered = new ArrayList<>(model.numberedInStreamOrder());
        dueNumbered.removeIf(request -> request.deadlineAt == null || model.now <= request.deadlineAt);
        due.addAll(dueNumbered);
        final List<OwnRequestLedger.Outcome> actual = expire(ledger, model.now);
        assertThat(actual).as(context).hasSameSizeAs(due);
        for (int i = 0; i < due.size(); i++) {
            assertOutcome(actual.get(i), due.get(i), Status.DEADLINE_EXCEEDED, Model.unfinished(due.get(i)));
            model.removeTicket(due.get(i).ticket);
        }
    }

    static void close(final OwnRequestLedger ledger, final Model model, final Random random, final String context) {
        if (random.nextBoolean()) {
            final List<RequestModel> numbered = model.numberedInStreamOrder();
            final long last = numbered.isEmpty() || random.nextBoolean()
                    ? 0
                    : numbered.get(random.nextInt(numbered.size())).streamId;
            final List<RequestModel> cut = new ArrayList<>(numbered);
            cut.removeIf(request -> request.streamId <= last);
            final List<OwnRequestLedger.Outcome> actual = ledger.endAfter(last);
            assertThat(actual).as(context).hasSameSizeAs(cut);
            for (int i = 0; i < cut.size(); i++) {
                assertOutcome(actual.get(i), cut.get(i), Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
                model.removeTicket(cut.get(i).ticket);
            }
        }
        final List<RequestModel> queued = model.queuedInTicketOrder();
        final List<OwnRequestLedger.Outcome> actual = ledger.onClosing();
        assertThat(actual).as(context).hasSameSizeAs(queued);
        for (int i = 0; i < queued.size(); i++) {
            assertOutcome(actual.get(i), queued.get(i), Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
            model.removeTicket(queued.get(i).ticket);
        }
        model.closing = true;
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

    static void transportClosed(final OwnRequestLedger ledger, final Model model, final String context) {
        final List<RequestModel> expected = new ArrayList<>(model.numberedInStreamOrder());
        expected.addAll(model.queuedInTicketOrder());
        final List<OwnRequestLedger.Outcome> actual = ledger.onTransportClosed(false);
        assertThat(actual).as(context).hasSameSizeAs(expected);
        for (int i = 0; i < expected.size(); i++) {
            assertOutcome(actual.get(i), expected.get(i), Status.UNAVAILABLE, Model.unfinished(expected.get(i)));
        }
        for (int index = 0; index < model.byTicket.size(); index++) {
            model.byTicket.set(index, Model.ABSENT_REQUEST);
        }
        assertInSync(ledger, model, context);
        assertThat(expire(ledger, Long.MAX_VALUE)).as(context).isEmpty();
    }

    @Override
    boolean isOwnRequestLedgerPart0() {
        return true;
    }

    abstract boolean isOwnRequestLedgerPart1();
}
