package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.Phase;

final class ConnectionPhaseFixture {

    static final int APP = FrameType.FIRST_APPLICATION;
    static final int RESERVED = 0x0006;
    static final long NO_ERROR = ErrorCode.NO_ERROR;
    static final long ERROR = ErrorCode.PROTOCOL_ERROR;

    private ConnectionPhaseFixture() {}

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
                connection.closeReceived(NO_ERROR, "");
            }
        },
        CLOSE_RECV_ERROR {
            @Override
            void apply(final ConnectionPhase connection) {
                connection.closeReceived(ERROR, "");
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

    static ConnectionPhase closing(final Phase established) {
        final ConnectionPhase subject = server(established);
        subject.closeSent(NO_ERROR);
        return subject;
    }

    static ConnectionPhase ended(final Phase established) {
        final ConnectionPhase subject = server(established);
        subject.connectionFailed();
        subject.transportClosed();
        return subject;
    }

    static boolean[] ackFlags() {
        return new boolean[] {false, true};
    }
}
