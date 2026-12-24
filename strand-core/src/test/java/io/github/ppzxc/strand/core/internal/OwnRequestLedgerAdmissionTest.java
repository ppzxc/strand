package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.MAX_FRAME;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.SUCCESS_STATUS;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class OwnRequestLedgerAdmissionTest {

    final Outbox outbox = new Outbox();
    final OwnRequestLedger ledger = new OwnRequestLedger(outbox, 1, 1);

    @Test
    void issueTicketHandsOutTicketsInOrder() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ledger.issueTicket()).isZero();
        softly.assertThat(ledger.issueTicket()).isEqualTo(1);
        softly.assertThat(ledger.nextTicket()).isEqualTo(2);
        softly.assertAll();
    }

    @Test
    void ticketAndStreamLookupsFindTheSameRequest() {
        final SoftAssertions softly = new SoftAssertions();
        OwnRequestLedgerFixture.accept(ledger, 1, 0);
        softly.assertThat(ledger.streamIdOf(0)).isEqualTo(1L);
        softly.assertThat(ledger.stateOfTicket(0)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
        softly.assertThat(ledger.stateOfStream(1)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
        softly.assertThat(ledger.openCount()).isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void refusalConsumesATicketButNoStreamNumber() {
        final SoftAssertions softly = new SoftAssertions();
        ledger.setPeerMaxConcurrentStreams(1);
        OwnRequestLedgerFixture.accept(ledger, 1, 0);
        softly.assertThat(ledger.open(TYPE, new byte[0], null, MAX_FRAME))
                .isEqualTo(OwnRequestLedger.Admission.STREAM_LIMIT);
        softly.assertThat(ledger.nextTicket()).isEqualTo(2);
        OwnRequestLedgerFixture.startWrite(outbox, ledger);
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
        OwnRequestLedgerFixture.writeAll(lastOutbox, last);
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
    void endedRequestIsInNoIndex() {
        final SoftAssertions softly = new SoftAssertions();
        OwnRequestLedgerFixture.accept(ledger, 1, 0);
        OwnRequestLedgerFixture.startWrite(outbox, ledger);
        ledger.onResponse(1, TYPE, SUCCESS_STATUS, new byte[0]);
        softly.assertThat(ledger.streamIdOf(0)).isNull();
        softly.assertThat(ledger.stateOfTicket(0)).isNull();
        softly.assertThat(ledger.stateOfStream(1)).isNull();
        softly.assertThat(ledger.openCount()).isZero();
        softly.assertThat(ledger.cancelTicket(0)).isNull();
        softly.assertThat(ledger.cancelStream(1, Status.CANCELLED)).isNull();
        softly.assertAll();
    }
}
