package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Preface, hello, and auth advances of a connection phase. */
@NullMarked
class ConnectionHandshake extends ConnectionEnding {

    ConnectionHandshake(final boolean server, final ConnectionPhase.Phase established) {
        super(server, established);
    }

    ConnectionPhase.Phase phase() {
        return closed ? ConnectionPhase.Phase.CLOSED : ending.exchanged() ? ConnectionPhase.Phase.CLOSING : established;
    }

    boolean hasPeerHello() {
        return established == ConnectionPhase.Phase.OWN_HELLO_ACK
                || established == ConnectionPhase.Phase.AUTH
                || established == ConnectionPhase.Phase.OPEN;
    }

    boolean hasPassedAuthGate() {
        return established == ConnectionPhase.Phase.OPEN;
    }

    boolean awaitingPreface() {
        return established == ConnectionPhase.Phase.PREFACE;
    }

    void prefaceVerified() {
        advance(ConnectionPhase.Phase.PREFACE, ConnectionPhase.Phase.FIRST_FRAME);
    }

    void firstFrameVerified() {
        advance(ConnectionPhase.Phase.FIRST_FRAME, ConnectionPhase.Phase.PEER_HELLO);
    }

    void peerHelloAcked() {
        advance(ConnectionPhase.Phase.PEER_HELLO, ConnectionPhase.Phase.OWN_HELLO_ACK);
    }

    void ownHelloAckReceived() {
        advance(ConnectionPhase.Phase.OWN_HELLO_ACK, ConnectionPhase.Phase.AUTH);
    }

    void authGatePassed() {
        advance(ConnectionPhase.Phase.AUTH, ConnectionPhase.Phase.OPEN);
    }

    private void advance(final ConnectionPhase.Phase from, final ConnectionPhase.Phase nextPhase) {
        if (established != from) {
            throw new IllegalStateException(from + " 단계의 사건인데 현재 수립 단계는 " + established);
        }
        established = nextPhase;
    }
}
