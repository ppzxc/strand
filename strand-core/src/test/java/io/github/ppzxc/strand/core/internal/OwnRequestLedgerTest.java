package io.github.ppzxc.strand.core.internal;

import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class OwnRequestLedgerTest extends OwnRequestLedgerPart6 {
    @Override
    boolean isOwnRequestLedgerPart6() {
        return true;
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
        final Outbox.QueueNode first = Objects.requireNonNull(outbox.first());
        softly.assertThat(first).isNotNull();
        final Outbox.QueueNode middle = Objects.requireNonNull(first.next);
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
}
