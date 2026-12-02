package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.Admission;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.ApplicationSend;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.Phase;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class ConnectionPhaseTest {

    private static final int APP = FrameType.FIRST_APPLICATION;
    private static final int RESERVED = 0x0006;
    private static final long NO_ERROR = ErrorCode.NO_ERROR;
    private static final long ERROR = ErrorCode.PROTOCOL_ERROR;

    private enum Event {
        PREFACE,
        FIRST_FRAME,
        PEER_HELLO,
        OWN_HELLO_ACK,
        AUTH_GATE
    }

    private static void apply(final Event event, final ConnectionPhase phase) {
        switch (event) {
            case PREFACE:
                phase.prefaceVerified();
                break;
            case FIRST_FRAME:
                phase.firstFrameVerified();
                break;
            case PEER_HELLO:
                phase.peerHelloAcked();
                break;
            case OWN_HELLO_ACK:
                phase.ownHelloAckReceived();
                break;
            default:
                phase.authGatePassed();
                break;
        }
    }

    private static ConnectionPhase server(final Phase target) {
        return reach(ConnectionPhase.server(), target);
    }

    private static ConnectionPhase client(final Phase target) {
        return reach(ConnectionPhase.client(), target);
    }

    private static Phase[] establishing() {
        return new Phase[] {
            Phase.PREFACE, Phase.FIRST_FRAME, Phase.PEER_HELLO, Phase.OWN_HELLO_ACK, Phase.AUTH, Phase.OPEN
        };
    }

    @CanIgnoreReturnValue
    private static ConnectionPhase reach(final ConnectionPhase phase, final Phase target) {
        final Event[] path = {Event.PREFACE, Event.FIRST_FRAME, Event.PEER_HELLO, Event.OWN_HELLO_ACK, Event.AUTH_GATE};
        for (final Event event : path) {
            if (phase.phase() == target) {
                break;
            }
            if (phase.phase() == Phase.FIRST_FRAME && event == Event.PREFACE) {
                continue;
            }
            apply(event, phase);
        }
        assertThat(phase.phase()).isEqualTo(target);
        return phase;
    }

    @Test
    void serverStartsAtPrefaceAndClientAfterIt() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ConnectionPhase.server().phase()).isEqualTo(Phase.PREFACE);
        softly.assertThat(ConnectionPhase.client().phase()).isEqualTo(Phase.FIRST_FRAME);
        softly.assertAll();
    }

    static Stream<Arguments> transitions() {
        return Stream.of(
                Arguments.of(Phase.PREFACE, Event.PREFACE, Phase.FIRST_FRAME),
                Arguments.of(Phase.FIRST_FRAME, Event.FIRST_FRAME, Phase.PEER_HELLO),
                Arguments.of(Phase.PEER_HELLO, Event.PEER_HELLO, Phase.OWN_HELLO_ACK),
                Arguments.of(Phase.OWN_HELLO_ACK, Event.OWN_HELLO_ACK, Phase.AUTH),
                Arguments.of(Phase.AUTH, Event.AUTH_GATE, Phase.OPEN));
    }

    @ParameterizedTest
    @MethodSource("transitions")
    void eventAdvancesOnlyFromItsOwnPhase(final Phase from, final Event event, final Phase destination) {
        final SoftAssertions softly = new SoftAssertions();
        for (final Phase phase : establishing()) {
            final ConnectionPhase subject = server(phase);
            if (phase == from) {
                apply(event, subject);
                softly.assertThat(subject.phase()).isEqualTo(destination);
            } else {
                softly.assertThatThrownBy(() -> apply(event, subject)).isInstanceOf(IllegalStateException.class);
                softly.assertThat(subject.phase()).isEqualTo(phase);
            }
        }
        softly.assertAll();
    }

    @Test
    void awaitingQueriesFollowThePhase() {
        final SoftAssertions softly = new SoftAssertions();
        for (final Phase phase : establishing()) {
            final ConnectionPhase subject = server(phase);
            softly.assertThat(subject.awaitingPreface()).isEqualTo(phase == Phase.PREFACE);
            softly.assertThat(subject.awaitingFirstFrame()).isEqualTo(phase == Phase.FIRST_FRAME);
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("establishingPhases")
    void closeAndReservedTypesAreNeverGated(final Phase phase) {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(server(phase).admit(FrameType.CLOSE, false)).isEqualTo(Admission.ALLOW);
        softly.assertThat(server(phase).admit(RESERVED, false)).isEqualTo(Admission.RESERVED);
        softly.assertThat(server(phase).admit(0, false)).isEqualTo(Admission.RESERVED);
        softly.assertAll();
    }

    static Stream<Phase> establishingPhases() {
        return Stream.of(establishing());
    }

    static Stream<Arguments> admissions() {
        final Admission allowed = Admission.ALLOW;
        final Admission connectionError = Admission.CONNECTION_ERROR;
        return Stream.of(
                Arguments.of(
                        Phase.PEER_HELLO,
                        allowed,
                        connectionError,
                        connectionError,
                        connectionError,
                        connectionError,
                        connectionError,
                        connectionError),
                Arguments.of(
                        Phase.OWN_HELLO_ACK,
                        connectionError,
                        allowed,
                        connectionError,
                        connectionError,
                        connectionError,
                        connectionError,
                        connectionError),
                Arguments.of(
                        Phase.AUTH,
                        connectionError,
                        connectionError,
                        null,
                        null,
                        connectionError,
                        connectionError,
                        connectionError),
                Arguments.of(
                        Phase.OPEN,
                        connectionError,
                        connectionError,
                        connectionError,
                        connectionError,
                        allowed,
                        allowed,
                        allowed));
    }

    @ParameterizedTest
    @MethodSource("admissions")
    void allowedTypesPerPhase(
            final Phase phase,
            final Admission hello,
            final Admission helloAck,
            final @Nullable Admission auth,
            final @Nullable Admission authAck,
            final Admission ping,
            final Admission reset,
            final Admission application) {
        final SoftAssertions softly = new SoftAssertions();
        for (final ConnectionPhase subject : new ConnectionPhase[] {server(phase), client(phase)}) {
            softly.assertThat(subject.admit(FrameType.HELLO, false)).isEqualTo(hello);
            softly.assertThat(subject.admit(FrameType.HELLO, true)).isEqualTo(helloAck);
            softly.assertThat(subject.admit(FrameType.PING, false)).isEqualTo(ping);
            softly.assertThat(subject.admit(FrameType.PING, true)).isEqualTo(ping);
            softly.assertThat(subject.admit(FrameType.RESET, false)).isEqualTo(reset);
            softly.assertThat(subject.admit(APP, false)).isEqualTo(application);
            softly.assertThat(subject.admit(APP + 5, false)).isEqualTo(application);
        }
        if (auth != null) {
            softly.assertThat(server(phase).admit(FrameType.AUTH, false)).isEqualTo(auth);
            softly.assertThat(server(phase).admit(FrameType.AUTH, true)).isEqualTo(authAck);
            softly.assertThat(client(phase).admit(FrameType.AUTH, false)).isEqualTo(auth);
            softly.assertThat(client(phase).admit(FrameType.AUTH, true)).isEqualTo(authAck);
        }
        softly.assertAll();
    }

    @Test
    void authDirectionDependsOnRole() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(server(Phase.AUTH).admit(FrameType.AUTH, false)).isEqualTo(Admission.ALLOW);
        softly.assertThat(server(Phase.AUTH).admit(FrameType.AUTH, true)).isEqualTo(Admission.CONNECTION_ERROR);
        softly.assertThat(client(Phase.AUTH).admit(FrameType.AUTH, true)).isEqualTo(Admission.ALLOW);
        softly.assertThat(client(Phase.AUTH).admit(FrameType.AUTH, false)).isEqualTo(Admission.CONNECTION_ERROR);
        softly.assertAll();
    }

    @Test
    void preEstablishedPhasesAdmitNothingElse() {
        final SoftAssertions softly = new SoftAssertions();
        for (final Phase phase : new Phase[] {Phase.PREFACE, Phase.FIRST_FRAME}) {
            final ConnectionPhase subject = server(phase);
            softly.assertThat(subject.admit(FrameType.HELLO, false)).isEqualTo(Admission.CONNECTION_ERROR);
            softly.assertThat(subject.admit(FrameType.PING, false)).isEqualTo(Admission.CONNECTION_ERROR);
            softly.assertThat(subject.admit(APP, false)).isEqualTo(Admission.CONNECTION_ERROR);
        }
        softly.assertAll();
    }

    @Test
    void sendsAreDeferredAndIdlePingSuppressedUntilTheGateOpens() {
        final SoftAssertions softly = new SoftAssertions();
        for (final Phase phase : establishing()) {
            final boolean open = phase == Phase.OPEN;
            final ApplicationSend expected = open ? ApplicationSend.NOW : ApplicationSend.DEFER;
            softly.assertThat(server(phase).applicationSend()).isEqualTo(expected);
            if (phase != Phase.PREFACE) {
                softly.assertThat(client(phase).applicationSend()).isEqualTo(expected);
            }
            softly.assertThat(server(phase).mayIdlePing()).isEqualTo(open);
        }
        softly.assertAll();
    }

    private enum CloseEvent {
        CLOSE_SENT_OK {
            @Override
            void apply(final ConnectionPhase connection) {
                connection.closeSent(NO_ERROR);
            }
        },
        CLOSE_SENT_ERROR {
            @Override
            void apply(final ConnectionPhase connection) {
                connection.closeSent(ERROR);
            }
        },
        CLOSE_RECV_OK {
            @Override
            void apply(final ConnectionPhase connection) {
                connection.closeReceived(NO_ERROR);
            }
        },
        CLOSE_RECV_ERROR {
            @Override
            void apply(final ConnectionPhase connection) {
                connection.closeReceived(ERROR);
            }
        },
        CONNECTION_FAILED {
            @Override
            void apply(final ConnectionPhase connection) {
                connection.connectionFailed();
            }
        },
        DISCONNECTED {
            @Override
            void apply(final ConnectionPhase connection) {
                connection.transportDisconnected();
            }
        },
        PENDING_EMPTY {
            @Override
            void apply(final ConnectionPhase connection) {
                connection.pendingStreamsReachedZero();
            }
        },
        TRANSPORT_CLOSED {
            @Override
            void apply(final ConnectionPhase connection) {
                connection.transportClosed();
            }
        };

        abstract void apply(ConnectionPhase connection);
    }

    private static ConnectionPhase closing(final Phase established) {
        final ConnectionPhase subject = server(established);
        subject.closeSent(NO_ERROR);
        return subject;
    }

    private static ConnectionPhase ended(final Phase established) {
        final ConnectionPhase subject = server(established);
        subject.connectionFailed();
        subject.transportClosed();
        return subject;
    }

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

    @ParameterizedTest
    @MethodSource("closeTransitions")
    void closeEventFromOpen(final CloseEvent event, final Phase next, final boolean due) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = server(Phase.OPEN);
        event.apply(subject);
        softly.assertThat(subject.phase()).isEqualTo(next);
        softly.assertThat(subject.shouldCloseTransport()).isEqualTo(due);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("establishingPhases")
    void closeExchangeIsPossibleInEveryEstablishingPhase(final Phase established) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase[] subjects = established == Phase.PREFACE
                ? new ConnectionPhase[] {server(established)}
                : new ConnectionPhase[] {server(established), client(established)};
        for (final ConnectionPhase subject : subjects) {
            subject.closeReceived(NO_ERROR);
            softly.assertThat(subject.phase()).isEqualTo(Phase.CLOSING);
            softly.assertThat(subject.closeExchanged()).isTrue();
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("establishingPhases")
    void closingKeepsAdmittingFramesByEstablishment(final Phase established) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase open = server(established);
        final ConnectionPhase closing = closing(established);
        for (final int type : new int[] {FrameType.HELLO, FrameType.AUTH, FrameType.PING, FrameType.RESET, APP}) {
            for (final boolean ack : new boolean[] {false, true}) {
                softly.assertThat(closing.admit(type, ack)).isEqualTo(open.admit(type, ack));
            }
        }
        softly.assertThat(closing.applicationSend()).isEqualTo(open.applicationSend());
        softly.assertThat(closing.mayIdlePing()).isEqualTo(open.mayIdlePing());
        softly.assertThat(closing.admit(FrameType.CLOSE, false)).isEqualTo(Admission.ALLOW);
        softly.assertThat(closing.admit(RESERVED, false)).isEqualTo(Admission.RESERVED);
        softly.assertAll();
    }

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

    static Stream<Arguments> secondCloses() {
        return Stream.of(
                Arguments.of(NO_ERROR, NO_ERROR),
                Arguments.of(NO_ERROR, ERROR),
                Arguments.of(ERROR, NO_ERROR),
                Arguments.of(ERROR, ERROR));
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
