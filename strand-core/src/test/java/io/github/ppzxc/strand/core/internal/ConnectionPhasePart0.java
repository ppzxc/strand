package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.Admission;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.Phase;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.params.provider.Arguments;

@NullMarked
abstract class ConnectionPhasePart0 {

    static final int APP = FrameType.FIRST_APPLICATION;
    static final int RESERVED = 0x0006;
    static final long NO_ERROR = ErrorCode.NO_ERROR;
    static final long ERROR = ErrorCode.PROTOCOL_ERROR;

    enum Event {
        PREFACE,
        FIRST_FRAME,
        PEER_HELLO,
        OWN_HELLO_ACK,
        AUTH_GATE
    }

    enum CloseEvent {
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

    static void apply(final Event event, final ConnectionPhase phase) {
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

    static Phase[] establishing() {
        return new Phase[] {
            Phase.PREFACE, Phase.FIRST_FRAME, Phase.PEER_HELLO, Phase.OWN_HELLO_ACK, Phase.AUTH, Phase.OPEN
        };
    }

    @CanIgnoreReturnValue
    static ConnectionPhase reach(final ConnectionPhase phase, final Phase target) {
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

    static ConnectionPhase server(final Phase target) {
        return reach(ConnectionPhase.server(), target);
    }

    static ConnectionPhase client(final Phase target) {
        return reach(ConnectionPhase.client(), target);
    }

    static ConnectionPhase[] subjectsFor(final Phase phase) {
        return phase == Phase.PREFACE
                ? new ConnectionPhase[] {server(phase)}
                : new ConnectionPhase[] {server(phase), client(phase)};
    }

    static Stream<Arguments> transitions() {
        return Stream.of(
                Arguments.of(Phase.PREFACE, Event.PREFACE, Phase.FIRST_FRAME),
                Arguments.of(Phase.FIRST_FRAME, Event.FIRST_FRAME, Phase.PEER_HELLO),
                Arguments.of(Phase.PEER_HELLO, Event.PEER_HELLO, Phase.OWN_HELLO_ACK),
                Arguments.of(Phase.OWN_HELLO_ACK, Event.OWN_HELLO_ACK, Phase.AUTH),
                Arguments.of(Phase.AUTH, Event.AUTH_GATE, Phase.OPEN));
    }

    static Stream<Phase> establishingPhases() {
        return Stream.of(establishing());
    }

    static Stream<Arguments> admissions() {
        final Admission allowed = Admission.ALLOW;
        final Admission connectionError = Admission.CONNECTION_ERROR;
        final Admission[] rejectedAuth = {connectionError, connectionError, connectionError, connectionError};
        return Stream.of(
                Arguments.of(
                        Phase.PEER_HELLO,
                        allowed,
                        connectionError,
                        rejectedAuth,
                        connectionError,
                        connectionError,
                        connectionError),
                Arguments.of(
                        Phase.OWN_HELLO_ACK,
                        connectionError,
                        allowed,
                        rejectedAuth,
                        connectionError,
                        connectionError,
                        connectionError),
                Arguments.of(
                        Phase.AUTH,
                        connectionError,
                        connectionError,
                        new Admission[] {allowed, connectionError, connectionError, allowed},
                        connectionError,
                        connectionError,
                        connectionError),
                Arguments.of(Phase.OPEN, connectionError, connectionError, rejectedAuth, allowed, allowed, allowed));
    }

    abstract boolean isConnectionPhasePart0();
}
