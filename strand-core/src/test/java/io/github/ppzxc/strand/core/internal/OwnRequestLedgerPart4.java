package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class OwnRequestLedgerPart4 extends OwnRequestLedgerPart3 {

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

    @Override
    boolean isOwnRequestLedgerPart3() {
        return true;
    }

    abstract boolean isOwnRequestLedgerPart4();
}
