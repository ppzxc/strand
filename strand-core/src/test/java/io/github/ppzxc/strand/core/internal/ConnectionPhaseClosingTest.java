package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.APP;
import static io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.ERROR;
import static io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.NO_ERROR;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.ConnectionPhase.Admission;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.Phase;
import io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.CloseEvent;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class ConnectionPhaseClosingTest {

    static Stream<Arguments> closeTransitions() {
        final Phase closing = Phase.CLOSING;
        final Phase closed = Phase.CLOSED;

        return Stream.of(
                Arguments.of(CloseEvent.CLOSE_SENT_OK, closing, false),
                Arguments.of(CloseEvent.CLOSE_SENT_ERROR, closing, true),
                Arguments.of(CloseEvent.CLOSE_RECV_OK, closing, false),
                Arguments.of(CloseEvent.CLOSE_RECV_ERROR, closing, true),
                Arguments.of(CloseEvent.CONNECTION_FAILED, closing, true),
                Arguments.of(CloseEvent.DISCONNECTED, Phase.OPEN, true),
                Arguments.of(CloseEvent.PENDING_EMPTY, Phase.OPEN, false),
                Arguments.of(CloseEvent.TRANSPORT_CLOSED, closed, false));
    }

    static Stream<Arguments> secondCloses() {
        return Stream.of(
                Arguments.of(NO_ERROR, NO_ERROR),
                Arguments.of(NO_ERROR, ERROR),
                Arguments.of(ERROR, NO_ERROR),
                Arguments.of(ERROR, ERROR));
    }

    @ParameterizedTest
    @MethodSource("closeTransitions")
    void closeEventFromOpen(final CloseEvent event, final Phase next, final boolean due) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = ConnectionPhaseFixture.server(Phase.OPEN);
        event.apply(subject);
        softly.assertThat(subject.phase()).isEqualTo(next);
        softly.assertThat(subject.shouldCloseTransport()).isEqualTo(due);
        softly.assertAll();
    }

    @Test
    void closingContinuesEstablishmentEvents() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = ConnectionPhaseFixture.closing(Phase.PEER_HELLO);
        subject.peerHelloAcked();
        subject.ownHelloAckReceived();
        subject.authGatePassed();
        softly.assertThat(subject.phase()).isEqualTo(Phase.CLOSING);
        softly.assertThat(subject.admit(APP, false)).isEqualTo(Admission.ALLOW);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("secondCloses")
    void onlyTheFirstReceivedCloseIsFirst(final long first, final long second) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = ConnectionPhaseFixture.server(Phase.OPEN);
        softly.assertThat(subject.closeReceived(first, "")).isTrue();
        softly.assertThat(subject.closeReceived(second, "")).isFalse();
        softly.assertAll();
    }

    @Test
    void malformedCloseIsNotTheFirstClose() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = ConnectionPhaseFixture.server(Phase.OPEN);
        subject.connectionFailed();
        softly.assertThat(subject.closeExchanged()).isTrue();
        softly.assertThat(subject.closeReceived(NO_ERROR, "")).isTrue();
        softly.assertAll();
    }

    @Test
    void sentCloseDoesNotCountAsReceived() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = ConnectionPhaseFixture.closing(Phase.OPEN);
        softly.assertThat(subject.closeReceived(NO_ERROR, "")).isTrue();
        softly.assertThat(subject.closeReceived(NO_ERROR, "")).isFalse();
        softly.assertAll();
    }

    @Test
    void errorCloseWhileClosingClosesAtOnce() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = ConnectionPhaseFixture.closing(Phase.OPEN);
        softly.assertThat(subject.shouldCloseTransport()).isFalse();
        subject.closeReceived(ERROR, "");
        softly.assertThat(subject.shouldCloseTransport()).isTrue();
        softly.assertAll();
    }

    @Test
    void closingEndsNormallyWhenNoStreamsRemainOrIsAborted() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = ConnectionPhaseFixture.closing(Phase.OPEN);
        subject.pendingStreamsReachedZero();
        softly.assertThat(subject.phase()).isEqualTo(Phase.CLOSING);
        softly.assertThat(subject.shouldCloseTransport()).isTrue();
        softly.assertAll();
    }

    @ParameterizedTest
    @EnumSource(
            value = CloseEvent.class,
            names = {"CONNECTION_FAILED", "DISCONNECTED", "CLOSE_RECV_ERROR"})
    void failureWhileClosingIsNotANormalEnd(final CloseEvent event) {
        final ConnectionPhase subject = ConnectionPhaseFixture.closing(Phase.OPEN);
        event.apply(subject);
        assertThat(subject.shouldCloseTransport()).isTrue();
    }
}
