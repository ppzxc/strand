package io.github.ppzxc.strand.core.internal;

import java.util.Iterator;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Ack waits and connection settlement. */
@NullMarked
public class EndpointSettlement extends EndpointOutbound {

    protected EndpointSettlement(final boolean server, final EndpointConfig config) {
        super(server, config);
    }

    protected void refuseUnhandedRequests() {
        final Iterator<Long> pending = pendingPeerIds.keySet().iterator();
        while (pending.hasNext()) {
            final long streamId = pending.next();
            if (streamId > drainedStreamId) {
                pending.remove();
                send(Frames.reset(streamId, ErrorCode.REFUSED));
                refusedRequests.add(streamId);
            }
        }
    }

    protected long sendAwaitingAck(
            final byte[] frame, final LivenessTimers.Kind kind, final byte @Nullable [] payload) {
        final Outbox.QueueNode node = send(frame);
        node.waitId = timers.await(kind, payload);
        return node.waitId;
    }

    public OptionalLong nextDeadlineNanos() {
        final OptionalLong millis = nextDeadline();
        return millis.isPresent() ? OptionalLong.of(Deadlines.millisToNanos(millis.getAsLong())) : millis;
    }

    protected static Extensions scanExtensions(final byte[] bytes, final int off, final int extensionsLength) {
        return scanExtensions(bytes, off, extensionsLength, Frames.HEADER_SIZE);
    }

    protected void handleResponse(
            final byte[] bytes, final int off, final int size, final int extensionsLength, final long streamId) {
        final OwnRequestLedger.Outcome outcome = ledger.onResponse(
                streamId,
                Frames.typeOf(bytes, off),
                Frames.statusOf(bytes, off),
                bodyOf(bytes, off, size, extensionsLength));
        if (outcome == null) {

            return;
        }
        applyOutcome(outcome);
    }

    protected void endQueuedRequests() {
        for (final OwnRequestLedger.Outcome outcome : ledger.onClosing()) {
            applyOutcome(outcome);
        }
    }

    protected void conclude() {
        if (!phase.isEnded()) {
            if (ledger.openCount() == 0 && pendingPeerIds.isEmpty()) {
                phase.pendingStreamsReachedZero();
            }
            if (phase.shouldCloseTransport()) {
                phase.transportClosed();
                slicer.discard();
                timers.clear();
                for (final OwnRequestLedger.Outcome outcome : ledger.onTransportClosed(phase.endedByDisconnect())) {
                    applyOutcome(outcome);
                }
                deferredPings.clear();
                pendingPeerIds.clear();
                events.add(Event.closed(phase.closeReason()));
            }
        }
    }

    protected void sendClientAuth() {
        final byte[] auth = Frames.auth(config.getAuthMechanism(), config.getAuthCredentials());
        if (exceedsPeerFrameSize(auth)) {
            phase.connectionFailed();
        } else {
            sendAwaitingAck(auth, LivenessTimers.Kind.AUTH, null);
        }
    }
}
