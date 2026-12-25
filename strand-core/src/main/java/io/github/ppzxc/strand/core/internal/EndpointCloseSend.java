package io.github.ppzxc.strand.core.internal;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

public class EndpointCloseSend extends EndpointSettlement {

    protected EndpointCloseSend(final boolean server, final EndpointConfig config) {
        super(server, config);
    }

    protected void sendHello() {
        sendAwaitingAck(Frames.hello(config), LivenessTimers.Kind.HELLO, null);
    }

    protected long sendPing(final byte[] payload) {
        return sendAwaitingAck(Frames.control(FrameType.PING, 0, payload), LivenessTimers.Kind.PING, payload);
    }

    protected void handleClose(
            final byte[] bytes, final int off, final int size, final int extensionsLength, final long streamId) {
        final int payloadSize = size - Frames.HEADER_SIZE - extensionsLength;
        long lastStreamId = 0;
        boolean malformed = extensionsLength != 0 || streamId != 0 || payloadSize < CLOSE_MIN_SIZE;
        if (!malformed) {
            lastStreamId = Frames.readLong(bytes, off + Frames.HEADER_SIZE + CLOSE_CODE_SIZE);

            malformed = lastStreamId != 0
                    && (!isOwnSpace(lastStreamId)
                            || lastStreamId < 0
                            || lastStreamId > ledger.highestWrittenStreamId());
        }
        if (malformed) {
            phase.connectionFailed();
            return;
        }
        final long errorCode = ErrorCode.normalizeReceived(Frames.readUnsignedInt(bytes, off + Frames.HEADER_SIZE));
        final String reason =
                receivedReason(bytes, off + Frames.HEADER_SIZE + CLOSE_MIN_SIZE, payloadSize - CLOSE_MIN_SIZE);
        if (phase.closeReceived(errorCode, reason)) {
            for (final OwnRequestLedger.Outcome outcome : ledger.endAfter(lastStreamId)) {
                applyOutcome(outcome);
            }
        }
        endQueuedRequests();
    }

    public boolean respond(final long streamId, final int status, final byte[] payload) {
        if (!Status.isValid(status)) {
            throw new IllegalArgumentException("status는 0~16이어야 한다: " + status);
        }
        final Integer type = pendingPeerIds.get(streamId);
        boolean responded = false;
        if (type != null) {
            final byte[] frame = Frames.response(type, streamId, status, payload);
            if (exceedsPeerFrameSize(frame)) {
                throw oversizeFrame("응답");
            }
            pendingPeerIds.remove(streamId);
            send(frame);
            conclude();
            responded = true;
        }
        return responded;
    }

    public void refuseRequest(final long streamId) {
        if (pendingPeerIds.remove(streamId) == null) {
            return;
        }
        send(Frames.reset(streamId, ErrorCode.REFUSED));
        conclude();
    }

    protected void expireRequests() {
        if (ledger.expire(now, this::applyOutcome)) {
            conclude();
        }
    }

    protected void endOwnRequest(final OwnRequestLedger.@Nullable Outcome outcome) {
        if (outcome == null) {
            return;
        }
        applyOutcome(outcome);
        if (outcome.numbered()) {

            conclude();
        }
    }

    public void close(final int errorCode, final String reason) {
        Objects.requireNonNull(reason, "reason");
        if (!ErrorCode.isCloseCode(errorCode)) {
            throw new IllegalArgumentException("CLOSE에 쓸 수 없는 error_code: " + errorCode);
        }
        if (!phase.isActive()) {
            return;
        }
        if (errorCode != ErrorCode.NO_ERROR) {
            refuseUnhandedRequests();
        }
        final long maxFrameSize = phase.hasPeerHello() ? peerFrameLimit : EndpointConfig.MIN_FRAME_SIZE;
        final int reasonCapacity = (int) Math.max(0, maxFrameSize - Frames.HEADER_SIZE - Frames.CLOSE_FIXED_BYTES);
        send(Frames.close(errorCode, highestPeerId, utf8Prefix(reason, reasonCapacity)));
        phase.closeSent(errorCode);
        endQueuedRequests();
        conclude();
    }
}
