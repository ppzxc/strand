package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class ConnectionPhase {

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

    private enum Ending {
        NONE,

        CLOSING,

        DRAINED,

        FAILED,

        DISCONNECTED;

        boolean exchanged() {
            return this != NONE && this != DISCONNECTED;
        }

        Ending afterNormalClose() {
            return this == NONE ? CLOSING : this == DISCONNECTED ? FAILED : this;
        }

        static Ending afterError() {
            return FAILED;
        }

        Ending afterDisconnect() {
            return this == NONE ? DISCONNECTED : this == CLOSING || this == DRAINED ? FAILED : this;
        }

        Ending afterPendingStreamsZero() {
            return this == CLOSING ? DRAINED : this;
        }

        boolean due() {
            return this == DRAINED || this == FAILED || this == DISCONNECTED;
        }
    }

    private final boolean serverSide;

    private Phase established;

    private Ending ending = Ending.NONE;

    private boolean peerCloseReceived;

    private boolean closed;

    private CloseReason.@Nullable Sender firstCloseSender;

    private long errorCloseCode;

    private CloseReason.@Nullable Sender errorCloseSender;

    private boolean disconnected;

    private ConnectionPhase(final boolean server, final Phase established) {
        this.serverSide = server;
        this.established = established;
    }

    static ConnectionPhase server() {
        return new ConnectionPhase(true, Phase.PREFACE);
    }

    static ConnectionPhase client() {
        return new ConnectionPhase(false, Phase.FIRST_FRAME);
    }

    Phase phase() {
        return closed ? Phase.CLOSED : ending.exchanged() ? Phase.CLOSING : established;
    }

    boolean hasPeerHello() {
        return established == Phase.OWN_HELLO_ACK || established == Phase.AUTH || established == Phase.OPEN;
    }

    boolean hasPassedAuthGate() {
        return established == Phase.OPEN;
    }

    boolean awaitingPreface() {
        return established == Phase.PREFACE;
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

    CloseReason closeReason() {
        return errorCloseSender != null
                ? CloseReason.errorClose(errorCloseCode, errorCloseSender)
                : disconnected
                        ? CloseReason.disconnected()
                        : CloseReason.close(firstCloseSender != null ? firstCloseSender : CloseReason.Sender.LOCAL);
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

    void prefaceVerified() {
        advance(Phase.PREFACE, Phase.FIRST_FRAME);
    }

    void firstFrameVerified() {
        advance(Phase.FIRST_FRAME, Phase.PEER_HELLO);
    }

    void peerHelloAcked() {
        advance(Phase.PEER_HELLO, Phase.OWN_HELLO_ACK);
    }

    void ownHelloAckReceived() {
        advance(Phase.OWN_HELLO_ACK, Phase.AUTH);
    }

    void authGatePassed() {
        advance(Phase.AUTH, Phase.OPEN);
    }

    void closeSent(final long errorCode) {
        exchange(errorCode, CloseReason.Sender.LOCAL);
    }

    boolean closeReceived(final long errorCode) {
        final boolean first = !closed && !peerCloseReceived;
        if (!closed) {
            peerCloseReceived = true;
            exchange(errorCode, CloseReason.Sender.PEER);
        }
        return first;
    }

    void connectionFailed() {
        connectionFailed(ErrorCode.PROTOCOL_ERROR);
    }

    void connectionFailed(final long errorCode) {
        if (!closed) {
            if (errorCloseSender == null) {
                errorCloseCode = errorCode;
                errorCloseSender = CloseReason.Sender.LOCAL;
            }
            ending = Ending.afterError();
        }
    }

    void transportDisconnected() {
        if (!closed) {
            if (!ending.due()) {
                disconnected = true;
            }
            ending = ending.afterDisconnect();
        }
    }

    void pendingStreamsReachedZero() {
        if (!closed) {
            ending = ending.afterPendingStreamsZero();
        }
    }

    boolean endedByDisconnect() {
        return disconnected;
    }

    void transportClosed() {
        closed = true;
    }

    private void exchange(final long errorCode, final CloseReason.Sender sender) {
        if (!closed) {
            if (firstCloseSender == null) {
                firstCloseSender = sender;
            }
            if (errorCode != ErrorCode.NO_ERROR && errorCloseSender == null) {
                errorCloseCode = errorCode;
                errorCloseSender = sender;
            }
            if (errorCode == ErrorCode.NO_ERROR) {
                ending = ending.afterNormalClose();
            } else {
                ending = Ending.afterError();
            }
        }
    }

    private void advance(final Phase from, final Phase nextPhase) {
        if (established != from) {
            throw new IllegalStateException(from + " 단계의 사건인데 현재 수립 단계는 " + established);
        }
        established = nextPhase;
    }
}
