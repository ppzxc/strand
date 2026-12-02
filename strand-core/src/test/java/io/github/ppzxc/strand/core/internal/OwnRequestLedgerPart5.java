package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class OwnRequestLedgerPart5 extends OwnRequestLedgerPart4 {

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

    @Override
    boolean isOwnRequestLedgerPart4() {
        return true;
    }

    abstract boolean isOwnRequestLedgerPart5();
}
