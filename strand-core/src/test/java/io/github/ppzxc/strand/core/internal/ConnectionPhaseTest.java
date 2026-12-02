package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.ConnectionPhase.ApplicationSend;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.Phase;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class ConnectionPhaseTest extends ConnectionPhasePart3 {
    @Override
    boolean isConnectionPhasePart3() {
        return true;
    }

    @Test
    void isActiveOnlyWhileNoCloseExchanged() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(server(Phase.OPEN).isActive()).isTrue();
        softly.assertThat(server(Phase.AUTH).isActive()).isTrue();
        softly.assertThat(closing(Phase.OPEN).isActive()).isFalse();
        softly.assertThat(ended(Phase.OPEN).isActive()).isFalse();
        softly.assertAll();
    }

    @ParameterizedTest
    @EnumSource(CloseEvent.class)
    void endedConnectionIgnoresEveryEvent(final CloseEvent event) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = ended(Phase.OPEN);
        event.apply(subject);
        softly.assertThat(subject.phase()).isEqualTo(Phase.CLOSED);
        softly.assertThat(subject.isEnded()).isTrue();
        softly.assertThat(subject.shouldCloseTransport()).isFalse();
        softly.assertThat(subject.closeReceived(NO_ERROR)).isFalse();
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("establishingPhases")
    void endedConnectionSendsNothing(final Phase established) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = ended(established);
        softly.assertThat(subject.mayIdlePing()).isFalse();
        softly.assertThat(subject.applicationSend()).isEqualTo(ApplicationSend.REFUSE);
        for (final int type :
                new int[] {FrameType.CLOSE, FrameType.HELLO, FrameType.AUTH, FrameType.PING, FrameType.RESET, APP}) {
            softly.assertThatThrownBy(() -> subject.admit(type, false)).isInstanceOf(IllegalStateException.class);
        }
        softly.assertAll();
    }

    @Test
    void disconnectAfterDrainedIsNotANormalEnd() {
        final ConnectionPhase subject = closing(Phase.OPEN);
        subject.pendingStreamsReachedZero();
        subject.transportDisconnected();
        assertThat(subject.shouldCloseTransport()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(
            value = CloseEvent.class,
            names = {"CLOSE_SENT_OK", "CLOSE_RECV_OK", "CLOSE_SENT_ERROR", "CONNECTION_FAILED"})
    void closeExchangeAfterDisconnectMovesToClosingAsAnError(final CloseEvent event) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = server(Phase.OPEN);
        subject.transportDisconnected();
        event.apply(subject);
        softly.assertThat(subject.phase()).isEqualTo(Phase.CLOSING);
        softly.assertThat(subject.closeExchanged()).isTrue();
        softly.assertThat(subject.shouldCloseTransport()).isTrue();
        softly.assertAll();
    }

    @Test
    void repeatedDisconnectIsIdempotentAndFailedStaysFailed() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = server(Phase.OPEN);
        subject.transportDisconnected();
        subject.transportDisconnected();
        softly.assertThat(subject.closeExchanged()).isFalse();
        softly.assertThat(subject.phase()).isEqualTo(Phase.OPEN);
        final ConnectionPhase failed = closing(Phase.OPEN);
        failed.connectionFailed();
        failed.pendingStreamsReachedZero();
        failed.transportDisconnected();
        softly.assertThat(failed.shouldCloseTransport()).isTrue();
        softly.assertThat(failed.phase()).isEqualTo(Phase.CLOSING);
        softly.assertAll();
    }

    @Test
    void pendingStreamsZeroDoesNotMakeADisconnectNormal() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase disconnected = server(Phase.OPEN);
        disconnected.transportDisconnected();
        disconnected.pendingStreamsReachedZero();
        softly.assertThat(disconnected.closeExchanged()).isFalse();
        softly.assertThat(disconnected.shouldCloseTransport()).isTrue();
        softly.assertAll();
    }
}
