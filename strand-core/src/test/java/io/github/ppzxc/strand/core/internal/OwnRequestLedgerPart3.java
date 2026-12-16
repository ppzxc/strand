package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.List;
import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

abstract class OwnRequestLedgerPart3 extends OwnRequestLedgerPart2 {

    List<OutboundMessage> drain() {
        return writeAll(outbox, ledger);
    }

    @Test
    void outcomeTellsNumberedFromQueuedRequests() {
        final SoftAssertions softly = new SoftAssertions();
        accept(1, 0);
        final long queuedTicket = ledger.queue(TYPE, new byte[0], null);
        softly.assertThat(Objects.requireNonNull(ledger.cancelTicket(0)).numbered())
                .isTrue();
        softly.assertThat(Objects.requireNonNull(ledger.cancelTicket(queuedTicket))
                        .numbered())
                .isFalse();
        softly.assertAll();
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

    @Test
    void ledgerAgreesWithModelUnderRandomEventOrder() {
        for (long seed = 0; seed < 400; seed++) {
            final long scenarioSeed = seed;
            assertThatCode(() -> runScenario(scenarioSeed)).doesNotThrowAnyException();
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

    @Override
    boolean isOwnRequestLedgerPart2() {
        return true;
    }

    abstract boolean isOwnRequestLedgerPart3();
}
