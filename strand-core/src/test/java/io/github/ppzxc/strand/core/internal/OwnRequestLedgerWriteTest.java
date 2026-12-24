package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.SUCCESS_STATUS;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.TYPE;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.accept;
import static io.github.ppzxc.strand.core.internal.OwnRequestLedgerFixture.startWrite;

import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class OwnRequestLedgerWriteTest {

    final Outbox outbox = new Outbox();
    final OwnRequestLedger ledger = new OwnRequestLedger(outbox, 1, 1);

    @Test
    void highestWrittenNumberChangesOnlyOnWriteStarted() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ledger.highestWrittenStreamId()).isZero();
        accept(ledger, 1, 0);
        accept(ledger, 3, 1);
        softly.assertThat(ledger.highestWrittenStreamId()).isZero();
        startWrite(outbox, ledger);
        softly.assertThat(ledger.highestWrittenStreamId()).isEqualTo(3);
        accept(ledger, 5, 2);
        ledger.cancelStream(5, Status.CANCELLED);
        ledger.onResponse(1, TYPE, SUCCESS_STATUS, new byte[0]);
        softly.assertThat(ledger.highestWrittenStreamId()).isEqualTo(3);
        softly.assertAll();
    }

    @Test
    void duplicateWriteStartedLeavesTheUnwrittenListIntact() {
        final SoftAssertions softly = new SoftAssertions();
        accept(ledger, 1, 0);
        accept(ledger, 3, 1);
        accept(ledger, 5, 2);
        final Outbox.QueueNode first = Objects.requireNonNull(outbox.first());
        final Outbox.QueueNode middle = Objects.requireNonNull(first.next);
        ledger.onWriteStarted(middle);
        ledger.onWriteStarted(middle);

        softly.assertThat(ledger.lastUnwrittenNode()).isNotNull();
        softly.assertThat(OwnRequestLedgerFixture.drain(outbox, ledger)).hasSize(3);
        softly.assertThat(ledger.stateOfStream(1)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        softly.assertThat(ledger.stateOfStream(3)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        softly.assertThat(ledger.stateOfStream(5)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        softly.assertThat(ledger.lastUnwrittenNode()).isNull();
        softly.assertAll();
    }

    @Test
    void lastUnwrittenRequestNodeIsReported() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ledger.lastUnwrittenNode()).isNull();
        accept(ledger, 1, 0);
        accept(ledger, 3, 1);
        final Outbox.QueueNode last = ledger.lastUnwrittenNode();
        softly.assertThat(last).isNotNull();
        softly.assertThat(ledger.cancelStream(3, Status.CANCELLED)).isNotNull();
        softly.assertThat(ledger.lastUnwrittenNode()).isNotSameAs(last).isNotNull();
        startWrite(outbox, ledger);
        softly.assertThat(ledger.lastUnwrittenNode()).isNull();
        softly.assertAll();
    }
}
