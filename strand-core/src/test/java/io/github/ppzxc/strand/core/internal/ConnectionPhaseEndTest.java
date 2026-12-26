package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.NO_ERROR;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.ConnectionPhase.Phase;
import io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.CloseEvent;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ConnectionPhaseEndTest {

    @Test
    void isActiveOnlyWhileNoCloseExchanged() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ConnectionPhaseFixture.server(Phase.OPEN).isActive()).isTrue();
        softly.assertThat(ConnectionPhaseFixture.server(Phase.AUTH).isActive()).isTrue();
        softly.assertThat(ConnectionPhaseFixture.closing(Phase.OPEN).isActive()).isFalse();
        softly.assertThat(ConnectionPhaseFixture.ended(Phase.OPEN).isActive()).isFalse();
        softly.assertAll();
    }

    @ParameterizedTest
    @EnumSource(CloseEvent.class)
    void endedConnectionIgnoresEveryEvent(final CloseEvent event) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = ConnectionPhaseFixture.ended(Phase.OPEN);
        event.apply(subject);
        softly.assertThat(subject.phase()).isEqualTo(Phase.CLOSED);
        softly.assertThat(subject.isEnded()).isTrue();
        softly.assertThat(subject.shouldCloseTransport()).isFalse();
        softly.assertThat(subject.closeReceived(NO_ERROR, "")).isFalse();
        softly.assertAll();
    }

    @Test
    void disconnectAfterDrainedIsNotANormalEnd() {
        final ConnectionPhase subject = ConnectionPhaseFixture.closing(Phase.OPEN);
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
        final ConnectionPhase subject = ConnectionPhaseFixture.server(Phase.OPEN);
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
        final ConnectionPhase subject = ConnectionPhaseFixture.server(Phase.OPEN);
        subject.transportDisconnected();
        subject.transportDisconnected();
        softly.assertThat(subject.closeExchanged()).isFalse();
        softly.assertThat(subject.phase()).isEqualTo(Phase.OPEN);
        final ConnectionPhase failed = ConnectionPhaseFixture.closing(Phase.OPEN);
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
        final ConnectionPhase disconnected = ConnectionPhaseFixture.server(Phase.OPEN);
        disconnected.transportDisconnected();
        disconnected.pendingStreamsReachedZero();
        softly.assertThat(disconnected.closeExchanged()).isFalse();
        softly.assertThat(disconnected.shouldCloseTransport()).isTrue();
        softly.assertAll();
    }

    @Test
    void errorEndStaysErrorEnd() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = ConnectionPhaseFixture.server(Phase.OPEN);
        subject.connectionFailed();
        subject.closeReceived(NO_ERROR, "");

        softly.assertThat(subject.closeReason().kind()).isEqualTo(CloseReason.Kind.ERROR_CLOSE);
        softly.assertThat(subject.closeReason().errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
        softly.assertAll();
    }
}
