package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.Nullable;

class ConnectionEnding {

    enum Ending {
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

    final boolean serverSide;

    ConnectionPhase.Phase established;

    Ending ending = Ending.NONE;

    boolean peerCloseReceived;

    boolean closed;

    CloseReason.@Nullable Sender firstCloseSender;

    long errorCloseCode;

    CloseReason.@Nullable Sender errorCloseSender;

    String reasonText = "";

    boolean disconnected;

    ConnectionEnding(final boolean server, final ConnectionPhase.Phase established) {
        this.serverSide = server;
        this.established = established;
    }

    CloseReason closeReason() {
        return errorCloseSender != null
                ? CloseReason.errorClose(errorCloseCode, errorCloseSender, reasonText)
                : disconnected
                        ? CloseReason.disconnected()
                        : CloseReason.close(
                                firstCloseSender != null ? firstCloseSender : CloseReason.Sender.LOCAL, reasonText);
    }

    void closeSent(final long errorCode) {
        exchange(errorCode, CloseReason.Sender.LOCAL, "");
    }

    boolean closeReceived(final long errorCode, final String reason) {
        final boolean first = !closed && !peerCloseReceived;
        if (!closed) {
            peerCloseReceived = true;
            exchange(errorCode, CloseReason.Sender.PEER, reason);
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
                reasonText = "";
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

    private void exchange(final long errorCode, final CloseReason.Sender sender, final String reason) {
        if (!closed) {
            if (firstCloseSender == null) {
                firstCloseSender = sender;
                reasonText = reason;
            }
            if (errorCode != ErrorCode.NO_ERROR && errorCloseSender == null) {
                errorCloseCode = errorCode;
                errorCloseSender = sender;
                reasonText = reason;
            }
            if (errorCode == ErrorCode.NO_ERROR) {
                ending = ending.afterNormalClose();
            } else {
                ending = Ending.afterError();
            }
        }
    }
}
