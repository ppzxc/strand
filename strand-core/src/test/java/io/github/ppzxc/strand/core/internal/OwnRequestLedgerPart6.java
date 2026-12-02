package io.github.ppzxc.strand.core.internal;

import java.util.List;
import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class OwnRequestLedgerPart6 extends OwnRequestLedgerPart5 {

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

    @Override
    boolean isOwnRequestLedgerPart5() {
        return true;
    }

    abstract boolean isOwnRequestLedgerPart6();
}
