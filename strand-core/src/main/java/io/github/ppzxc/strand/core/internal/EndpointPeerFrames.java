package io.github.ppzxc.strand.core.internal;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Peer frame handlers. */
@NullMarked
class EndpointPeerFrames extends EndpointClock {

    protected EndpointPeerFrames(final boolean server, final EndpointConfig config) {
        super(server, config);
    }

    protected void handleReset(final long streamId, final byte[] bytes, final int payloadAt, final int payloadSize) {
        if (isInvalidStreamId(streamId) || payloadSize != RESET_SIZE) {
            connectionError();
            return;
        }
        if (isOwnSpace(streamId)) {
            final OwnRequestLedger.Outcome outcome = ledger.onReset(streamId, Frames.readUnsignedInt(bytes, payloadAt));
            if (outcome != null) {
                applyOutcome(outcome);
            }
        } else if (pendingPeerIds.remove(streamId) != null) {

            events.add(Event.requestReset(streamId, Frames.readUnsignedInt(bytes, payloadAt)));
        }
    }

    protected void handleRequest(
            final int type,
            final Extensions extensionsResult,
            final long streamId,
            final byte[] bytes,
            final int off,
            final int size,
            final int extensionsLength) {
        if (streamId <= highestPeerId) {
            connectionError();
        } else {
            highestPeerId = streamId;
            if (!phase.closeExchanged()) {
                admitPeerRequest(type, extensionsResult, streamId, bytes, off, size, extensionsLength);
            }
        }
    }

    protected void acceptHelloAck(final int payloadSize) {
        if (payloadSize == 0) {
            phase.ownHelloAckReceived();
            timers.ackReceived(LivenessTimers.Kind.HELLO, null);
        } else {
            connectionError();
        }
    }

    protected void acceptPeerHello(final byte[] bytes, final int payloadAt, final int payloadSize) {
        final PeerLimits peer = peerLimitsOf(bytes, payloadAt, payloadSize);
        if (peer == null) {
            connectionError();
        } else {
            applyPeerHello(peer);
        }
    }

    protected void acceptServerMechanism(
            final byte[] bytes, final int payloadAt, final int payloadSize, final int mechanismLength) {
        final String mechanism = new String(bytes, payloadAt + 1, mechanismLength, StandardCharsets.US_ASCII);
        if (EndpointConfig.isValidAuthMechanism(mechanism)) {
            final byte[] credentials =
                    Arrays.copyOfRange(bytes, payloadAt + 1 + mechanismLength, payloadAt + payloadSize);
            authPending = true;
            events.add(Event.authenticationRequired(mechanism, credentials));
        } else {
            connectionError();
        }
    }

    protected void handlePing(final boolean ack, final byte[] bytes, final int payloadAt, final int payloadSize) {
        if (payloadSize != PING_PAYLOAD_SIZE) {
            connectionError();
            return;
        }

        final byte[] payload = Arrays.copyOfRange(bytes, payloadAt, payloadAt + PING_PAYLOAD_SIZE);
        if (ack) {

            timers.ackReceived(LivenessTimers.Kind.PING, payload);
        } else {
            send(Frames.control(FrameType.PING, Flags.ACK, payload));
        }
    }

    protected long requestUntil(
            final int type, final byte[] payload, final @Nullable Long deadlineAt, final byte[] extensions) {
        final ConnectionPhase.ApplicationSend send = phase.applicationSend();
        final long ticket;
        if (send == ConnectionPhase.ApplicationSend.DEFER) {
            ticket = ledger.queue(type, payload, deadlineAt, extensions);
        } else if (phase.isActive()) {
            ticket = ledger.nextTicket();
            if (refuseLocally(ticket, ledger.open(type, payload, deadlineAt, peerFrameLimit, extensions))
                    == OwnRequestLedger.Admission.OVERSIZE) {
                throw oversizeFrame("요청");
            }
        } else {
            ticket = ledger.issueTicket();
            failLocally(ticket);
        }
        return ticket;
    }

    protected void admitQueued(final long ticket, final OwnRequestLedger.Admission admission) {
        if (refuseLocally(ticket, admission) == OwnRequestLedger.Admission.OVERSIZE) {
            failLocally(ticket);
        }
    }
}
