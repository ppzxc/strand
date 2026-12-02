package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

@NullMarked
final class ConnectionPhase extends ConnectionHandshake {

    enum Phase {
        PREFACE,

        FIRST_FRAME,

        PEER_HELLO,

        OWN_HELLO_ACK,

        AUTH,

        OPEN,

        CLOSING,

        CLOSED
    }

    enum Admission {
        ALLOW,
        CONNECTION_ERROR,

        RESERVED
    }

    enum ApplicationSend {
        NOW,

        DEFER,

        REFUSE
    }

    private ConnectionPhase(final boolean server, final Phase established) {
        super(server, established);
    }

    static ConnectionPhase server() {
        return new ConnectionPhase(true, Phase.PREFACE);
    }

    static ConnectionPhase client() {
        return new ConnectionPhase(false, Phase.FIRST_FRAME);
    }

    boolean awaitingFirstFrame() {
        return established == Phase.FIRST_FRAME;
    }

    boolean isEnded() {
        return closed;
    }

    boolean closeExchanged() {
        return ending.exchanged();
    }

    boolean isActive() {
        return !ending.exchanged() && !closed;
    }

    boolean shouldCloseTransport() {
        return !closed && ending.due();
    }

    Admission admit(final int type, final boolean ack) {
        if (closed) {
            throw new IllegalStateException("끝난 연결은 받은 프레임을 묻지 않는다");
        }
        final boolean allowed = type == FrameType.HELLO
                ? ack ? established == Phase.OWN_HELLO_ACK : established == Phase.PEER_HELLO
                : type == FrameType.AUTH ? established == Phase.AUTH && ack != serverSide : established == Phase.OPEN;
        return type == FrameType.CLOSE
                ? Admission.ALLOW
                : FrameType.isReserved(type)
                        ? Admission.RESERVED
                        : allowed ? Admission.ALLOW : Admission.CONNECTION_ERROR;
    }

    ApplicationSend applicationSend() {
        return closed
                ? ApplicationSend.REFUSE
                : established == Phase.OPEN ? ApplicationSend.NOW : ApplicationSend.DEFER;
    }

    boolean mayIdlePing() {
        return established == Phase.OPEN && !closed;
    }
}
