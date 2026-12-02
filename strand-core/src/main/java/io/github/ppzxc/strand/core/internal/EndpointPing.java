package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Ping deferral and disconnect. */
@NullMarked
public class EndpointPing extends EndpointCloseSend {

    protected EndpointPing(final boolean server, final EndpointConfig config) {
        super(server, config);
    }

    public void disconnect() {
        phase.transportDisconnected();
        conclude();
        output.disconnect();
    }

    public void abortClosing() {
        if (phase.phase() != ConnectionPhase.Phase.CLOSING) {
            return;
        }
        refuseUnhandedRequests();

        phase.pendingStreamsReachedZero();
        conclude();
    }

    protected void connectionError(final int errorCode) {
        refuseUnhandedRequests();
        if (!phase.closeExchanged()) {
            send(Frames.close(errorCode, highestPeerId));
            phase.closeSent(errorCode);
        }
        phase.connectionFailed(errorCode);
        conclude();
    }

    protected void closeWithoutClose() {
        phase.connectionFailed();
        conclude();
    }

    protected void applyPeerHello(final PeerLimits peer) {
        phase.peerHelloAcked();
        ledger.setPeerMaxConcurrentStreams(peer.streamLimit);
        peerFrameLimit = peer.maxFrameSize;
        send(Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        if (serverSide) {
            timers.authWaitStarted(now);
        } else {
            sendClientAuth();
        }
    }

    public void ping(final byte[] payload) {
        if (payload.length != PING_PAYLOAD_SIZE) {
            throw new IllegalArgumentException("PING payload는 정확히 8바이트여야 한다: " + payload.length);
        }
        final ConnectionPhase.ApplicationSend send = phase.applicationSend();
        if (send == ConnectionPhase.ApplicationSend.REFUSE) {
            return;
        }
        final byte[] copy = payload.clone();
        if (send == ConnectionPhase.ApplicationSend.DEFER) {
            deferredPings.addLast(new DeferredPing(copy, ledger.nextTicket()));
        } else {
            sendPing(copy);
        }
    }

    protected void releaseDeferredPing(final DeferredPing ping) {
        deferredPings.removeFirst();
        if (!phase.closeExchanged()) {
            sendPing(ping.payload);
        }
    }

    public void cancelRequest(final long ticket) {
        endOwnRequest(ledger.cancelTicket(ticket));
    }
}
