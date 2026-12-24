package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.TYPE;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.accept;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.drain;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.startWrite;

import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class OwnRequestLedgerResponseTest {

    static final int SUCCESS_STATUS = 0;
    final Outbox outbox = new Outbox();
    final OwnRequestLedger ledger = new OwnRequestLedger(outbox, 1, 1);

    @Test
    void responseToUnhandedRequestIsDiscardedAndKeepsFrame() {
        final SoftAssertions softly = new SoftAssertions();
        accept(ledger, 1, 0);
        accept(ledger, 3, 1);
        softly.assertThat(ledger.onResponse(1, TYPE, 7, new byte[0])).isNull();
        softly.assertThat(ledger.openCount()).isEqualTo(2);
        softly.assertThat(ledger.stateOfStream(1)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
        softly.assertThat(drain(outbox, ledger)).hasSize(2);
        softly.assertAll();
    }

    @Test
    void responseTypeMismatchIsLocalInternal() {
        accept(ledger, 1, 0);
        startWrite(outbox, ledger);
        OwnRequestLedgerFixture.verifyEnded(
                Objects.requireNonNull(ledger.onResponse(1, TYPE + 1, SUCCESS_STATUS, new byte[0])),
                1,
                Event.RESPONSE_MISMATCH,
                Certainty.RESPONSE,
                false);
    }

    @Test
    void reservedStatusIsUnknown() {
        accept(ledger, 1, 0);
        startWrite(outbox, ledger);
        OwnRequestLedgerFixture.verifyEnded(
                Objects.requireNonNull(ledger.onResponse(1, TYPE, 200, new byte[0])),
                1,
                Status.UNKNOWN,
                Certainty.RESPONSE,
                false);
    }

    @Test
    void responseToWrittenRequestIsResponse() {
        final SoftAssertions softly = new SoftAssertions();
        accept(ledger, 1, 0);
        startWrite(outbox, ledger);
        softly.assertThat(OwnRequestLedgerFixture.matchesEnded(
                        ledger.onResponse(1, TYPE, 7, new byte[0]), 1, 7, Certainty.RESPONSE, false))
                .isTrue();
        softly.assertThat(ledger.openCount()).isZero();
        softly.assertAll();
    }

    @Test
    void refusedResetIsNotProcessedEvenAfterWriteStarted() {
        accept(ledger, 1, 0);
        startWrite(outbox, ledger);
        OwnRequestLedgerFixture.verifyEnded(
                Objects.requireNonNull(ledger.onReset(1, ErrorCode.REFUSED)),
                1,
                Status.UNAVAILABLE,
                Certainty.NOT_PROCESSED,
                false);
    }

    @Test
    void resetToUnhandedRequestIsDiscardedAndHandedOffOneIsUnknown() {
        final SoftAssertions softly = new SoftAssertions();
        accept(ledger, 1, 0);
        accept(ledger, 3, 1);
        softly.assertThat(ledger.onReset(1, ErrorCode.CANCEL)).isNull();
        softly.assertThat(ledger.openCount()).isEqualTo(2);
        softly.assertThat(drain(outbox, ledger)).hasSize(2);
        accept(ledger, 5, 2);
        startWrite(outbox, ledger);
        softly.assertThat(OwnRequestLedgerFixture.matchesEnded(
                        ledger.onReset(5, ErrorCode.INTERNAL_ERROR), 5, Status.INTERNAL, Certainty.UNKNOWN, false))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void refusedResetOfUnwrittenRequestIsDiscarded() {
        final SoftAssertions softly = new SoftAssertions();
        accept(ledger, 1, 0);
        softly.assertThat(ledger.onReset(1, ErrorCode.REFUSED)).isNull();
        softly.assertThat(drain(outbox, ledger)).hasSize(1);
        softly.assertAll();
    }
}
