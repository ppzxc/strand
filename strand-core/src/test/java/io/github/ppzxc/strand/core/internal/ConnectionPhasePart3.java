package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.ConnectionPhase.Admission;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.Phase;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
abstract class ConnectionPhasePart3 extends ConnectionPhasePart2 {

    @Test
    void closingContinuesEstablishmentEvents() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = closing(Phase.PEER_HELLO);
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
        final ConnectionPhase subject = server(Phase.OPEN);
        softly.assertThat(subject.closeReceived(first)).isTrue();
        softly.assertThat(subject.closeReceived(second)).isFalse();
        softly.assertAll();
    }

    @Test
    void malformedCloseIsNotTheFirstClose() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = server(Phase.OPEN);
        subject.connectionFailed();
        softly.assertThat(subject.closeExchanged()).isTrue();
        softly.assertThat(subject.closeReceived(NO_ERROR)).isTrue();
        softly.assertAll();
    }

    @Test
    void sentCloseDoesNotCountAsReceived() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = closing(Phase.OPEN);
        softly.assertThat(subject.closeReceived(NO_ERROR)).isTrue();
        softly.assertThat(subject.closeReceived(NO_ERROR)).isFalse();
        softly.assertAll();
    }

    @Test
    void errorCloseWhileClosingClosesAtOnce() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = closing(Phase.OPEN);
        softly.assertThat(subject.shouldCloseTransport()).isFalse();
        subject.closeReceived(ERROR);
        softly.assertThat(subject.shouldCloseTransport()).isTrue();
        softly.assertAll();
    }

    @Test
    void closingEndsNormallyWhenNoStreamsRemainOrIsAborted() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = closing(Phase.OPEN);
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
        final ConnectionPhase subject = closing(Phase.OPEN);
        event.apply(subject);
        assertThat(subject.shouldCloseTransport()).isTrue();
    }

    @Test
    void errorEndStaysErrorEnd() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = server(Phase.OPEN);
        subject.connectionFailed();
        subject.closeReceived(NO_ERROR);

        softly.assertThat(subject.closeReason().kind()).isEqualTo(CloseReason.Kind.ERROR_CLOSE);
        softly.assertThat(subject.closeReason().errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
        softly.assertAll();
    }

    @Override
    boolean isConnectionPhasePart2() {
        return true;
    }

    abstract boolean isConnectionPhasePart3();
}
