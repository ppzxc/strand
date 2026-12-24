package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.MAX_FRAME;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.TYPE;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.accept;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class OwnRequestLedgerQueueTest {

    final Outbox outbox = new Outbox();
    final OwnRequestLedger ledger = new OwnRequestLedger(outbox, 1, 1);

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
    void deadlineSurvivesNumbering() {
        final SoftAssertions softly = new SoftAssertions();
        ledger.queue(TYPE, new byte[0], 5L);
        softly.assertThat(ledger.openQueued(Long.MAX_VALUE, MAX_FRAME)).isEqualTo(OwnRequestLedger.Admission.ADMITTED);
        final List<OwnRequestLedger.Outcome> ended = OwnRequestLedgerFixture.expire(ledger, 6);
        softly.assertThat(ended).hasSize(1);
        softly.assertThat(OwnRequestLedgerFixture.matchesEnded(
                        ended.get(0), 1, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(OwnRequestLedgerFixture.drain(outbox, ledger)).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelQueuedRequestIsNotProcessedWithoutStreamAndReset() {
        final SoftAssertions softly = new SoftAssertions();
        final long ticket = ledger.queue(TYPE, new byte[0], null);
        softly.assertThat(ledger.stateOfTicket(ticket)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);
        softly.assertThat(ledger.streamIdOf(ticket)).isNull();
        softly.assertThat(ledger.openCount()).isZero();
        softly.assertThat(OwnRequestLedgerFixture.matchesEnded(
                        ledger.cancelTicket(ticket), 0, Status.CANCELLED, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(ledger.stateOfTicket(ticket)).isNull();
        softly.assertThat(ledger.cancelTicket(ticket)).isNull();
        softly.assertAll();
    }

    @Test
    void deadlineOfQueuedRequestIsNotProcessed() {
        final SoftAssertions softly = new SoftAssertions();
        ledger.queue(TYPE, new byte[0], 5L);
        softly.assertThat(OwnRequestLedgerFixture.expire(ledger, 5)).isEmpty();
        final List<OwnRequestLedger.Outcome> ended = OwnRequestLedgerFixture.expire(ledger, 6);
        softly.assertThat(ended).hasSize(1);
        softly.assertThat(OwnRequestLedgerFixture.matchesEnded(
                        ended.get(0), 0, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void expiryEndsQueuedBeforeNumberedWhateverTheDeadline() {
        accept(ledger, 1, 0, 3L);
        accept(ledger, 3, 1, 2L);
        ledger.queue(TYPE, new byte[0], 9L);
        ledger.queue(TYPE, new byte[0], 8L);
        final List<OwnRequestLedger.Outcome> ended = OwnRequestLedgerFixture.expire(ledger, 10);
        assertThat(ended).extracting(o -> o.streamId).containsExactly(0L, 0L, 1L, 3L);
    }

    @Test
    void outcomeTellsNumberedFromQueuedRequests() {
        final SoftAssertions softly = new SoftAssertions();
        accept(ledger, 1, 0);
        final long queuedTicket = ledger.queue(TYPE, new byte[0], null);
        softly.assertThat(Objects.requireNonNull(ledger.cancelTicket(0)).numbered())
                .isTrue();
        softly.assertThat(Objects.requireNonNull(ledger.cancelTicket(queuedTicket))
                        .numbered())
                .isFalse();
        softly.assertAll();
    }

    @Test
    void closingEndsOnlyQueuedRequests() {
        final SoftAssertions softly = new SoftAssertions();
        accept(ledger, 1, 0);
        ledger.queue(TYPE, new byte[0], null);
        ledger.queue(TYPE, new byte[0], null);
        final List<OwnRequestLedger.Outcome> ended = ledger.onClosing();
        softly.assertThat(ended).hasSize(2);
        softly.assertThat(OwnRequestLedgerFixture.matchesEnded(
                        ended.get(0), 0, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(ledger.stateOfStream(1)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
        softly.assertThat(ledger.openQueued(Long.MAX_VALUE, MAX_FRAME)).isEqualTo(OwnRequestLedger.Admission.NONE);
        softly.assertAll();
    }
}
