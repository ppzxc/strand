package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.MAX_FRAME;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.SUCCESS_STATUS;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.OwnRequestLedgerModel.Model;
import io.github.ppzxc.strand.core.internal.OwnRequestLedgerModel.Phase;
import io.github.ppzxc.strand.core.internal.OwnRequestLedgerModel.RequestModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;

@SuppressWarnings("PMD.LawOfDemeter")
final class OwnRequestLedgerModelEvents {

    private OwnRequestLedgerModelEvents() {}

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
            OwnRequestLedgerModel.number(model, request);
        } else {
            model.recordTicket(Model.ABSENT_REQUEST);
        }
    }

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
                OwnRequestLedgerModel.number(model, head);
            } else {
                model.removeTicket(head.ticket);
            }
        }
    }

    static void writeStarted(final OwnRequestLedger ledger, final Model model, final Outbox box, final String context) {
        long unwritten = 0;
        for (final RequestModel request : model.byTicket) {
            if (request != Model.ABSENT_REQUEST && request.phase == Phase.UNWRITTEN) {
                unwritten++;
            }
        }
        assertThat(OwnRequestLedgerFixture.writeAll(box, ledger))
                .as("쓰기 전 요청의 프레임만 쓰기 대기열에 있다 " + context)
                .hasSize((int) unwritten);
        for (final RequestModel request : model.byTicket) {
            if (request != Model.ABSENT_REQUEST && request.phase == Phase.UNWRITTEN) {
                request.phase = Phase.WRITTEN;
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
        OwnRequestLedgerModel.assertOutcome(
                Objects.requireNonNull(actual), request, Status.CANCELLED, Model.unfinished(request));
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
        OwnRequestLedgerModel.assertOutcome(
                Objects.requireNonNull(actual), request, Status.CANCELLED, Model.unfinished(request));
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
        assertThat(actual).as(context).isNotNull();
        if (actual != null) {
            assertThat(actual.streamId).as(context).isEqualTo(streamId);
            assertThat(actual.certainty).as(context).isEqualTo(response ? Certainty.RESPONSE : Certainty.UNKNOWN);
            assertThat(actual.resetToSend).isFalse();
        }
    }

    static void advance(final OwnRequestLedger ledger, final Model model, final int elapsedMs, final String context) {
        model.now += elapsedMs;
        final List<RequestModel> due = new ArrayList<>(model.queuedInTicketOrder());
        due.removeIf(request -> request.deadlineAt == null || model.now <= request.deadlineAt);
        final List<RequestModel> dueNumbered = new ArrayList<>(model.numberedInStreamOrder());
        dueNumbered.removeIf(request -> request.deadlineAt == null || model.now <= request.deadlineAt);
        due.addAll(dueNumbered);
        final List<OwnRequestLedger.Outcome> actual = OwnRequestLedgerFixture.expire(ledger, model.now);
        assertThat(actual).as(context).hasSameSizeAs(due);
        for (int i = 0; i < due.size(); i++) {
            OwnRequestLedgerModel.assertOutcome(
                    actual.get(i), due.get(i), Status.DEADLINE_EXCEEDED, Model.unfinished(due.get(i)));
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
                OwnRequestLedgerModel.assertOutcome(
                        actual.get(i), cut.get(i), Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
                model.removeTicket(cut.get(i).ticket);
            }
        }
        final List<RequestModel> queued = model.queuedInTicketOrder();
        final List<OwnRequestLedger.Outcome> actual = ledger.onClosing();
        assertThat(actual).as(context).hasSameSizeAs(queued);
        for (int i = 0; i < queued.size(); i++) {
            OwnRequestLedgerModel.assertOutcome(
                    actual.get(i), queued.get(i), Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
            model.removeTicket(queued.get(i).ticket);
        }
        model.closing = true;
    }

    static void transportClosed(final OwnRequestLedger ledger, final Model model, final String context) {
        final List<RequestModel> expected = new ArrayList<>(model.numberedInStreamOrder());
        expected.addAll(model.queuedInTicketOrder());
        final List<OwnRequestLedger.Outcome> actual = ledger.onTransportClosed(false);
        assertThat(actual).as(context).hasSameSizeAs(expected);
        for (int i = 0; i < expected.size(); i++) {
            OwnRequestLedgerModel.assertOutcome(
                    actual.get(i), expected.get(i), Status.UNAVAILABLE, Model.unfinished(expected.get(i)));
        }
        for (int index = 0; index < model.byTicket.size(); index++) {
            model.byTicket.set(index, Model.ABSENT_REQUEST);
        }
        OwnRequestLedgerModel.assertInSync(ledger, model, context);
        assertThat(OwnRequestLedgerFixture.expire(ledger, Long.MAX_VALUE))
                .as(context)
                .isEmpty();
    }
}
