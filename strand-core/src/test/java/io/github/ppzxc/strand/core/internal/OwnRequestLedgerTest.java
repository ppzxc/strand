package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason =
                "This model-based test manipulates its private reference-model records to compare generated event sequences; no production object boundary is crossed.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class OwnRequestLedgerTest {

    private static final int TYPE = 0x0100;
    private static final int SUCCESS_STATUS = 0;
    private static final long MAX_FRAME = HelloParams.DEFAULT_MAX_FRAME_SIZE;
    private static final String TICKET_CONTEXT = "ticket %d %s";

    private final Outbox outbox = new Outbox();
    private final OwnRequestLedger ledger = new OwnRequestLedger(outbox, 1, 1);

    private static List<OwnRequestLedger.Outcome> expire(final OwnRequestLedger target, final long now) {
        final List<OwnRequestLedger.Outcome> ended = new ArrayList<>();
        target.expire(now, ended::add);
        return ended;
    }

    private void accept(final long streamId, final long ticket) {
        accept(streamId, ticket, null);
    }

    private void accept(final long streamId, final long ticket, final @Nullable Long deadlineAt) {
        assertThat(ledger.nextTicket()).isEqualTo(ticket);
        assertThat(ledger.open(TYPE, new byte[0], deadlineAt, MAX_FRAME))
                .isEqualTo(OwnRequestLedger.Admission.ADMITTED);
        assertThat(ledger.streamIdOf(ticket)).isEqualTo(streamId);
    }

    @Test
    void outcomeTellsNumberedFromQueuedRequests() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        final long queuedTicket = ledger.queue(TYPE, new byte[0], null);
        softly.assertThat(ledger.cancelTicket(0).numbered()).isTrue();
        softly.assertThat(ledger.cancelTicket(queuedTicket).numbered()).isFalse();
        softly.assertAll();
    }

    private static boolean matchesEnded(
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

    private static void verifyEnded(
            final OwnRequestLedger.Outcome outcome,
            final long streamId,
            final int status,
            final Certainty certainty,
            final boolean reset) {
        assertThat(matchesEnded(outcome, streamId, status, certainty, reset)).isTrue();
    }

    @Test
    void ticketAndStreamLookupsFindTheSameRequest() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        softly.assertThat(ledger.streamIdOf(0)).isEqualTo(1L);
        softly.assertThat(ledger.stateOfTicket(0)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
        softly.assertThat(ledger.stateOfStream(1)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
        softly.assertThat(ledger.openCount()).isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void endedRequestIsInNoIndex() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        startWrite();
        ledger.onResponse(1, TYPE, SUCCESS_STATUS, new byte[0]);
        softly.assertThat(ledger.streamIdOf(0)).isNull();
        softly.assertThat(ledger.stateOfTicket(0)).isNull();
        softly.assertThat(ledger.stateOfStream(1)).isNull();
        softly.assertThat(ledger.openCount()).isZero();
        softly.assertThat(ledger.cancelTicket(0)).isNull();
        softly.assertThat(ledger.cancelStream(1, Status.CANCELLED)).isNull();
        softly.assertAll();
    }

    private enum Phase {
        QUEUED,
        UNWRITTEN,
        WRITTEN
    }

    private static final class RequestModel {
        final long ticket;
        final @Nullable Long deadlineAt;
        Phase phase = Phase.QUEUED;
        long streamId;

        RequestModel(final long ticket, final @Nullable Long deadlineAt) {
            this.ticket = ticket;
            this.deadlineAt = deadlineAt;
        }
    }

    private static final class Model {
        private static final RequestModel ABSENT_REQUEST = new RequestModel(-1, null);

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

    private static void assertOutcome(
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

    @Test
    void ledgerAgreesWithModelUnderRandomEventOrder() {
        for (long seed = 0; seed < 400; seed++) {
            final long scenarioSeed = seed;
            assertThatCode(() -> runScenario(scenarioSeed)).doesNotThrowAnyException();
        }
    }

    private static void runScenario(final long seed) {
        final Random random = new Random(seed);
        final boolean server = seed % 2 == 1;
        final long first = server ? 2 : 1;
        final Outbox box = new Outbox();
        final OwnRequestLedger ledger = new OwnRequestLedger(box, first, server ? 0 : 1);
        final long limit = seed % 3 == 0 ? 3 : HelloParams.DEFAULT_MAX_CONCURRENT_STREAMS;
        ledger.setPeerMaxConcurrentStreams(limit);
        final Model model = new Model(first, limit);
        for (int step = 0; step < 80; step++) {
            final String context = "seed " + seed + " step " + step;
            switch (random.nextInt(12)) {
                case 0:
                case 1:
                case 2:
                    submit(ledger, model, random, context);
                    break;
                case 3:
                    model.gate = true;
                    openQueued(ledger, model, Long.MAX_VALUE, context);
                    break;
                case 4:
                    openQueued(ledger, model, random.nextInt((int) model.nextTicket + 1), context);
                    break;
                case 5:
                    writeStarted(ledger, model, box, context);
                    break;
                case 6:
                    cancelTicket(ledger, model, random.nextInt((int) model.nextTicket + 2) - 1, context);
                    break;
                case 7:
                    cancelStream(ledger, model, first + 2L * random.nextInt((int) model.nextTicket + 2), context);
                    break;
                case 8:
                    respondOrReset(
                            ledger,
                            model,
                            first + 2L * random.nextInt((int) model.nextTicket + 2),
                            random.nextBoolean(),
                            context);
                    break;
                case 9:
                    advance(ledger, model, 1 + random.nextInt(4), context);
                    break;
                case 10:
                    close(ledger, model, random, context);
                    break;
                default:
                    if (random.nextInt(6) == 0) {
                        transportClosed(ledger, model, context);
                        return;
                    }
                    break;
            }
            assertInSync(ledger, model, context);
        }
        transportClosed(ledger, model, "seed " + seed + " end");
    }

    private static void submit(
            final OwnRequestLedger ledger, final Model model, final Random random, final String context) {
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

    private static void number(final Model model, final RequestModel request) {
        request.phase = Phase.UNWRITTEN;
        request.streamId = model.nextStream;
        model.nextStream += 2;
    }

    private static void openQueued(
            final OwnRequestLedger ledger, final Model model, final long before, final String context) {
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

    private static void writeStarted(
            final OwnRequestLedger ledger, final Model model, final Outbox box, final String context) {
        long unwritten = 0;
        for (final RequestModel request : model.byTicket) {
            if (request != Model.ABSENT_REQUEST && request.phase == Phase.UNWRITTEN) {
                unwritten++;
            }
        }
        assertThat(writeAll(box, ledger))
                .as("쓰기 전 요청의 프레임만 쓰기 대기열에 있다 " + context)
                .hasSize((int) unwritten);
        for (final RequestModel request : model.byTicket) {
            if (request != Model.ABSENT_REQUEST && request.phase == Phase.UNWRITTEN) {
                request.phase = Phase.WRITTEN;
            }
        }
    }

    private static void cancelTicket(
            final OwnRequestLedger ledger, final Model model, final long ticket, final String context) {
        final OwnRequestLedger.Outcome actual = ledger.cancelTicket(ticket);
        final RequestModel request = model.removeTicket(ticket);
        if (request == Model.ABSENT_REQUEST) {
            assertThat(actual).as(context).isNull();
            return;
        }
        assertOutcome(actual, request, Status.CANCELLED, Model.unfinished(request));
    }

    private static void cancelStream(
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

    private static void respondOrReset(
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

    private static void advance(
            final OwnRequestLedger ledger, final Model model, final int elapsedMs, final String context) {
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

    private static void close(
            final OwnRequestLedger ledger, final Model model, final Random random, final String context) {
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

    private static void transportClosed(final OwnRequestLedger ledger, final Model model, final String context) {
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

    private static void assertInSync(final OwnRequestLedger ledger, final Model model, final String context) {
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

    @Test
    void cancelQueuedRequestIsNotProcessedWithoutStreamAndReset() {
        final SoftAssertions softly = new SoftAssertions();
        final long ticket = ledger.queue(TYPE, new byte[0], null);
        softly.assertThat(ledger.stateOfTicket(ticket)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);
        softly.assertThat(ledger.streamIdOf(ticket)).isNull();
        softly.assertThat(ledger.openCount()).isZero();
        softly.assertThat(
                        matchesEnded(ledger.cancelTicket(ticket), 0, Status.CANCELLED, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(ledger.stateOfTicket(ticket)).isNull();
        softly.assertThat(ledger.cancelTicket(ticket)).isNull();
        softly.assertAll();
    }

    @Test
    void deadlineOfQueuedRequestIsNotProcessed() {
        final SoftAssertions softly = new SoftAssertions();
        ledger.queue(TYPE, new byte[0], 5L);
        softly.assertThat(expire(ledger, 5)).isEmpty();
        final List<OwnRequestLedger.Outcome> ended = expire(ledger, 6);
        softly.assertThat(ended).hasSize(1);
        softly.assertThat(matchesEnded(ended.get(0), 0, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void expiryEndsQueuedBeforeNumberedWhateverTheDeadline() {
        accept(1, 0, 3L);
        accept(3, 1, 2L);
        ledger.queue(TYPE, new byte[0], 9L);
        ledger.queue(TYPE, new byte[0], 8L);
        final List<OwnRequestLedger.Outcome> ended = expire(ledger, 10);
        assertThat(ended).extracting(o -> o.streamId).containsExactly(0L, 0L, 1L, 3L);
    }

    @Test
    void deadlineSurvivesNumbering() {
        final SoftAssertions softly = new SoftAssertions();
        ledger.queue(TYPE, new byte[0], 5L);
        softly.assertThat(ledger.openQueued(Long.MAX_VALUE, MAX_FRAME)).isEqualTo(OwnRequestLedger.Admission.ADMITTED);
        final List<OwnRequestLedger.Outcome> ended = expire(ledger, 6);
        softly.assertThat(ended).hasSize(1);
        softly.assertThat(matchesEnded(ended.get(0), 1, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(drain()).isEmpty();
        softly.assertAll();
    }

    @Test
    void queuedRequestsGetNumbersInTicketOrderBelowTheLimit() {
        final SoftAssertions softly = new SoftAssertions();
        final long ticketA = ledger.queue(TYPE, new byte[0], null);
        final long ticketB = ledger.queue(TYPE, new byte[0], null);
        final long ticketC = ledger.queue(TYPE, new byte[0], null);
        softly.assertThat(ledger.openQueued(ticketC, MAX_FRAME)).isEqualTo(OwnRequestLedger.Admission.ADMITTED);
        softly.assertThat(ledger.openQueued(ticketC, MAX_FRAME)).isEqualTo(OwnRequestLedger.Admission.ADMITTED);
        softly.assertThat(ledger.openQueued(ticketC, MAX_FRAME)).isEqualTo(OwnRequestLedger.Admission.NONE);
        softly.assertThat(ledger.streamIdOf(ticketA)).isEqualTo(1L);
        softly.assertThat(ledger.streamIdOf(ticketB)).isEqualTo(3L);
        softly.assertThat(ledger.stateOfTicket(ticketC)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);
        softly.assertAll();
    }

    @Test
    void refusalConsumesATicketButNoStreamNumber() {
        final SoftAssertions softly = new SoftAssertions();
        ledger.setPeerMaxConcurrentStreams(1);
        accept(1, 0);
        softly.assertThat(ledger.open(TYPE, new byte[0], null, MAX_FRAME))
                .isEqualTo(OwnRequestLedger.Admission.STREAM_LIMIT);
        softly.assertThat(ledger.nextTicket()).isEqualTo(2);
        startWrite();
        softly.assertThat(ledger.onResponse(1, TYPE, SUCCESS_STATUS, new byte[0]))
                .isNotNull();
        softly.assertThat(ledger.open(TYPE, new byte[0], null, MAX_FRAME))
                .isEqualTo(OwnRequestLedger.Admission.ADMITTED);
        softly.assertThat(ledger.streamIdOf(2)).isEqualTo(3L);
        softly.assertAll();
    }

    @Test
    void oversizeConsumesNeitherTicketNorStreamNumber() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ledger.open(TYPE, new byte[100], null, 64)).isEqualTo(OwnRequestLedger.Admission.OVERSIZE);
        softly.assertThat(ledger.nextTicket()).isZero();
        softly.assertThat(ledger.open(TYPE, new byte[0], null, MAX_FRAME))
                .isEqualTo(OwnRequestLedger.Admission.ADMITTED);
        softly.assertThat(ledger.streamIdOf(0)).isEqualTo(1L);
        softly.assertAll();
    }

    @Test
    void exhaustedNumbersRefuseBeforeTheConcurrencyLimit() {
        final SoftAssertions softly = new SoftAssertions();
        final Outbox lastOutbox = new Outbox();
        final OwnRequestLedger last = new OwnRequestLedger(lastOutbox, Long.MAX_VALUE, 1);
        last.setPeerMaxConcurrentStreams(1);
        softly.assertThat(last.open(TYPE, new byte[0], null, MAX_FRAME)).isEqualTo(OwnRequestLedger.Admission.ADMITTED);
        writeAll(lastOutbox, last);
        softly.assertThat(last.onResponse(Long.MAX_VALUE, TYPE, SUCCESS_STATUS, new byte[0]))
                .isNotNull();
        softly.assertThat(last.open(TYPE, new byte[0], null, MAX_FRAME))
                .isEqualTo(OwnRequestLedger.Admission.EXHAUSTED);
        softly.assertAll();
    }

    @Test
    void closingRefusesNewRequestsFirst() {
        ledger.setPeerMaxConcurrentStreams(0);
        ledger.onClosing();
        assertThat(ledger.open(TYPE, new byte[0], null, MAX_FRAME)).isEqualTo(OwnRequestLedger.Admission.CLOSING);
    }

    @Test
    void issueTicketHandsOutTicketsInOrder() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ledger.issueTicket()).isZero();
        softly.assertThat(ledger.issueTicket()).isEqualTo(1);
        softly.assertThat(ledger.nextTicket()).isEqualTo(2);
        softly.assertAll();
    }

    @Test
    void closingEndsOnlyQueuedRequests() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        ledger.queue(TYPE, new byte[0], null);
        ledger.queue(TYPE, new byte[0], null);
        final List<OwnRequestLedger.Outcome> ended = ledger.onClosing();
        softly.assertThat(ended).hasSize(2);
        softly.assertThat(matchesEnded(ended.get(0), 0, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(ledger.stateOfStream(1)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
        softly.assertThat(ledger.openQueued(Long.MAX_VALUE, MAX_FRAME)).isEqualTo(OwnRequestLedger.Admission.NONE);
        softly.assertAll();
    }

    @Test
    void cancelBeforeWriteIsNotProcessedWithoutReset() {
        accept(1, 0);
        verifyEnded(
                Objects.requireNonNull(ledger.cancelStream(1, Status.CANCELLED)),
                1,
                Status.CANCELLED,
                Certainty.NOT_PROCESSED,
                false);
    }

    @Test
    void cancelAfterWriteStartedSendsResetAndIsUnknown() {
        accept(1, 0);
        startWrite();
        verifyEnded(
                Objects.requireNonNull(ledger.cancelStream(1, Status.CANCELLED)),
                1,
                Status.CANCELLED,
                Certainty.UNKNOWN,
                true);
    }

    @Test
    void cancelByTicketJudgesTheSame() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        accept(3, 1);
        startWrite();
        accept(5, 2);
        softly.assertThat(matchesEnded(ledger.cancelTicket(0), 1, Status.CANCELLED, Certainty.UNKNOWN, true))
                .isTrue();
        softly.assertThat(matchesEnded(ledger.cancelTicket(2), 5, Status.CANCELLED, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void equalDeadlineEntriesKeepTicketsDistinctAndJudgeByState() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0, 5L);
        startWrite();
        accept(3, 1, 5L);
        softly.assertThat(expire(ledger, 5)).isEmpty();
        final List<OwnRequestLedger.Outcome> ended = expire(ledger, 6);
        softly.assertThat(ended).hasSize(2);
        softly.assertThat(ended).extracting(outcome -> outcome.ticket).containsExactly(0L, 1L);
        softly.assertThat(matchesEnded(ended.get(0), 1, Status.DEADLINE_EXCEEDED, Certainty.UNKNOWN, true))
                .isTrue();
        softly.assertThat(matchesEnded(ended.get(1), 3, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void deadlineEndsInStreamOrderNotDeadlineOrder() {
        accept(1, 0, 9L);
        accept(3, 1, 2L);
        accept(5, 2, 4L);
        final List<OwnRequestLedger.Outcome> ended = expire(ledger, 10);
        assertThat(ended).extracting(o -> o.streamId).containsExactly(1L, 3L, 5L);
    }

    @Test
    void responseToUnhandedRequestIsDiscardedAndKeepsFrame() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        accept(3, 1);
        softly.assertThat(ledger.onResponse(1, TYPE, 7, new byte[0])).isNull();
        softly.assertThat(ledger.openCount()).isEqualTo(2);
        softly.assertThat(ledger.stateOfStream(1)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
        softly.assertThat(drain()).hasSize(2);
        softly.assertAll();
    }

    @Test
    void responseTypeMismatchIsLocalInternal() {
        accept(1, 0);
        startWrite();
        verifyEnded(
                Objects.requireNonNull(ledger.onResponse(1, TYPE + 1, SUCCESS_STATUS, new byte[0])),
                1,
                Event.RESPONSE_MISMATCH,
                Certainty.RESPONSE,
                false);
    }

    @Test
    void reservedStatusIsUnknown() {
        accept(1, 0);
        startWrite();
        verifyEnded(
                Objects.requireNonNull(ledger.onResponse(1, TYPE, 200, new byte[0])),
                1,
                Status.UNKNOWN,
                Certainty.RESPONSE,
                false);
    }

    @Test
    void refusedResetIsNotProcessedEvenAfterWriteStarted() {
        accept(1, 0);
        startWrite();
        verifyEnded(
                Objects.requireNonNull(ledger.onReset(1, ErrorCode.REFUSED)),
                1,
                Status.UNAVAILABLE,
                Certainty.NOT_PROCESSED,
                false);
    }

    @Test
    void resetToUnhandedRequestIsDiscardedAndHandedOffOneIsUnknown() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        accept(3, 1);
        softly.assertThat(ledger.onReset(1, ErrorCode.CANCEL)).isNull();
        softly.assertThat(ledger.openCount()).isEqualTo(2);
        softly.assertThat(drain()).hasSize(2);
        accept(5, 2);
        startWrite();
        softly.assertThat(matchesEnded(
                        ledger.onReset(5, ErrorCode.INTERNAL_ERROR), 5, Status.INTERNAL, Certainty.UNKNOWN, false))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void requestsAfterCloseLastStreamIdAreNotProcessedAndFramesAreNotSent() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        startWrite();
        accept(3, 1);
        accept(5, 2);
        final List<OwnRequestLedger.Outcome> ended = ledger.endAfter(1);
        softly.assertThat(ended).hasSize(2);
        softly.assertThat(matchesEnded(ended.get(0), 3, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(matchesEnded(ended.get(1), 5, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(ledger.stateOfStream(1)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        softly.assertThat(ledger.stateOfStream(3)).isNull();
        softly.assertThat(drain()).isEmpty();
        softly.assertAll();
    }

    @Test
    void writtenRequestAfterCloseLastStreamIdIsNotProcessedWithoutReset() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        accept(3, 1);
        startWrite();
        accept(5, 2);
        final List<OwnRequestLedger.Outcome> ended = ledger.endAfter(1);
        softly.assertThat(ended).hasSize(2);
        softly.assertThat(matchesEnded(ended.get(0), 3, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(matchesEnded(ended.get(1), 5, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(ledger.stateOfStream(1)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        softly.assertAll();
    }

    @Test
    void refusedResetOfUnwrittenRequestIsDiscarded() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        softly.assertThat(ledger.onReset(1, ErrorCode.REFUSED)).isNull();
        softly.assertThat(drain()).hasSize(1);
        softly.assertAll();
    }

    @Test
    void responseToWrittenRequestIsResponse() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        startWrite();
        softly.assertThat(matchesEnded(ledger.onResponse(1, TYPE, 7, new byte[0]), 1, 7, Certainty.RESPONSE, false))
                .isTrue();
        softly.assertThat(ledger.openCount()).isZero();
        softly.assertAll();
    }

    @Test
    void transportClosedJudgesByStateAndClearsEverything() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        startWrite();
        accept(3, 1);
        final List<OwnRequestLedger.Outcome> ended = ledger.onTransportClosed(false);
        softly.assertThat(ended).hasSize(2);
        softly.assertThat(matchesEnded(ended.get(0), 1, Status.UNAVAILABLE, Certainty.UNKNOWN, false))
                .isTrue();
        softly.assertThat(matchesEnded(ended.get(1), 3, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(ledger.openCount()).isZero();
        softly.assertThat(ledger.streamIdOf(0)).isNull();
        softly.assertThat(ledger.streamIdOf(1)).isNull();
        softly.assertThat(drain()).isEmpty();
        softly.assertThat(expire(ledger, Long.MAX_VALUE)).isEmpty();
        softly.assertAll();
    }

    @Test
    void lastUnwrittenRequestNodeIsReported() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ledger.lastUnwrittenNode()).isNull();
        accept(1, 0);
        accept(3, 1);
        final Outbox.QueueNode last = ledger.lastUnwrittenNode();
        softly.assertThat(last).isNotNull();
        softly.assertThat(ledger.cancelStream(3, Status.CANCELLED)).isNotNull();
        softly.assertThat(ledger.lastUnwrittenNode()).isNotSameAs(last).isNotNull();
        startWrite();
        softly.assertThat(ledger.lastUnwrittenNode()).isNull();
        softly.assertAll();
    }

    @Test
    void highestWrittenNumberChangesOnlyOnWriteStarted() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ledger.highestWrittenStreamId()).isZero();
        accept(1, 0);
        accept(3, 1);
        softly.assertThat(ledger.highestWrittenStreamId()).isZero();
        startWrite();
        softly.assertThat(ledger.highestWrittenStreamId()).isEqualTo(3);
        accept(5, 2);
        ledger.cancelStream(5, Status.CANCELLED);
        ledger.onResponse(1, TYPE, SUCCESS_STATUS, new byte[0]);
        softly.assertThat(ledger.highestWrittenStreamId()).isEqualTo(3);
        softly.assertAll();
    }

    @Test
    void duplicateWriteStartedLeavesTheUnwrittenListIntact() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        accept(3, 1);
        accept(5, 2);
        final Outbox.QueueNode first = outbox.first();
        softly.assertThat(first).isNotNull();
        final Outbox.QueueNode middle = first.next;
        softly.assertThat(middle).isNotNull();
        ledger.onWriteStarted(middle);
        ledger.onWriteStarted(middle);

        softly.assertThat(ledger.lastUnwrittenNode()).isNotNull();
        softly.assertThat(drain()).hasSize(3);
        softly.assertThat(ledger.stateOfStream(1)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        softly.assertThat(ledger.stateOfStream(3)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        softly.assertThat(ledger.stateOfStream(5)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        softly.assertThat(ledger.lastUnwrittenNode()).isNull();
        softly.assertAll();
    }

    private void startWrite() {
        writeAll(outbox, ledger);
    }

    private List<OutboundMessage> drain() {
        return writeAll(outbox, ledger);
    }

    private static List<OutboundMessage> writeAll(final Outbox box, final OwnRequestLedger ledger) {
        final List<OutboundMessage> written = new ArrayList<>();
        for (Outbox.QueueNode node = box.first(); node != null; node = box.first()) {
            written.add(node.message);
            ledger.onWriteStarted(node);
            box.removeForWriting(node);
            ledger.onWriteCompleted(node);
        }
        return written;
    }
}
