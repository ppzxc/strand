package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.accept;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.matchesEnded;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.startWrite;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class OwnRequestLedgerEndTest {

    final Outbox outbox = new Outbox();
    final OwnRequestLedger ledger = new OwnRequestLedger(outbox, 1, 1);

    @Test
    void cancelBeforeWriteIsNotProcessedWithoutReset() {
        accept(ledger, 1, 0);
        OwnRequestLedgerFixture.verifyEnded(
                Objects.requireNonNull(ledger.cancelStream(1, Status.CANCELLED)),
                1,
                Status.CANCELLED,
                Certainty.NOT_PROCESSED,
                false);
    }

    @Test
    void cancelAfterWriteStartedSendsResetAndIsUnknown() {
        accept(ledger, 1, 0);
        startWrite(outbox, ledger);
        OwnRequestLedgerFixture.verifyEnded(
                Objects.requireNonNull(ledger.cancelStream(1, Status.CANCELLED)),
                1,
                Status.CANCELLED,
                Certainty.UNKNOWN,
                true);
    }

    @Test
    void cancelByTicketJudgesTheSame() {
        final SoftAssertions softly = new SoftAssertions();
        accept(ledger, 1, 0);
        accept(ledger, 3, 1);
        startWrite(outbox, ledger);
        accept(ledger, 5, 2);
        softly.assertThat(matchesEnded(ledger.cancelTicket(0), 1, Status.CANCELLED, Certainty.UNKNOWN, true))
                .isTrue();
        softly.assertThat(matchesEnded(ledger.cancelTicket(2), 5, Status.CANCELLED, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void equalDeadlineEntriesKeepTicketsDistinctAndJudgeByState() {
        final SoftAssertions softly = new SoftAssertions();
        accept(ledger, 1, 0, 5L);
        startWrite(outbox, ledger);
        accept(ledger, 3, 1, 5L);
        softly.assertThat(OwnRequestLedgerFixture.expire(ledger, 5)).isEmpty();
        final List<OwnRequestLedger.Outcome> ended = OwnRequestLedgerFixture.expire(ledger, 6);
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
        accept(ledger, 1, 0, 9L);
        accept(ledger, 3, 1, 2L);
        accept(ledger, 5, 2, 4L);
        final List<OwnRequestLedger.Outcome> ended = OwnRequestLedgerFixture.expire(ledger, 10);
        assertThat(ended).extracting(o -> o.streamId).containsExactly(1L, 3L, 5L);
    }

    @Test
    void requestsAfterCloseLastStreamIdAreNotProcessedAndFramesAreNotSent() {
        final SoftAssertions softly = new SoftAssertions();
        accept(ledger, 1, 0);
        startWrite(outbox, ledger);
        accept(ledger, 3, 1);
        accept(ledger, 5, 2);
        final List<OwnRequestLedger.Outcome> ended = ledger.endAfter(1);
        softly.assertThat(ended).hasSize(2);
        softly.assertThat(matchesEnded(ended.get(0), 3, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(matchesEnded(ended.get(1), 5, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(ledger.stateOfStream(1)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        softly.assertThat(ledger.stateOfStream(3)).isNull();
        softly.assertThat(OwnRequestLedgerFixture.drain(outbox, ledger)).isEmpty();
        softly.assertAll();
    }

    @Test
    void writtenRequestAfterCloseLastStreamIdIsNotProcessedWithoutReset() {
        final SoftAssertions softly = new SoftAssertions();
        accept(ledger, 1, 0);
        accept(ledger, 3, 1);
        startWrite(outbox, ledger);
        accept(ledger, 5, 2);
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
    void transportClosedJudgesByStateAndClearsEverything() {
        final SoftAssertions softly = new SoftAssertions();
        accept(ledger, 1, 0);
        startWrite(outbox, ledger);
        accept(ledger, 3, 1);
        final List<OwnRequestLedger.Outcome> ended = ledger.onTransportClosed(false);
        softly.assertThat(ended).hasSize(2);
        softly.assertThat(matchesEnded(ended.get(0), 1, Status.UNAVAILABLE, Certainty.UNKNOWN, false))
                .isTrue();
        softly.assertThat(matchesEnded(ended.get(1), 3, Status.UNAVAILABLE, Certainty.NOT_PROCESSED, false))
                .isTrue();
        softly.assertThat(ledger.openCount()).isZero();
        softly.assertThat(ledger.streamIdOf(0)).isNull();
        softly.assertThat(ledger.streamIdOf(1)).isNull();
        softly.assertThat(OwnRequestLedgerFixture.drain(outbox, ledger)).isEmpty();
        softly.assertThat(OwnRequestLedgerFixture.expire(ledger, Long.MAX_VALUE))
                .isEmpty();
        softly.assertAll();
    }
}
