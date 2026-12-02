package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Hello, auth gate, and queued requests. */
@NullMarked
public class EndpointAuthGate extends EndpointPeerFrames {

    protected EndpointAuthGate(final boolean server, final EndpointConfig config) {
        super(server, config);
    }

    public void credentialExpired() {
        closeForCredentialEnd(ErrorCode.NO_ERROR);
    }

    public void credentialRevoked() {
        closeForCredentialEnd(ErrorCode.UNAUTHENTICATED);
    }

    protected void handleApplication(
            final byte[] bytes,
            final int off,
            final int size,
            final int type,
            final int extensionsLength,
            final long streamId) {

        final Extensions extensionsResult =
                extensionsLength > MAX_EXT_LEN ? Extensions.MALFORMED : scanExtensions(bytes, off, extensionsLength);
        if (extensionsResult == Extensions.MALFORMED
                || phase.admit(type, false) != ConnectionPhase.Admission.ALLOW
                || isInvalidStreamId(streamId)) {
            connectionError();
        } else if (isOwnSpace(streamId)) {
            handleResponse(bytes, off, size, extensionsLength, streamId);
        } else {
            handleRequest(type, extensionsResult, streamId, bytes, off, size, extensionsLength);
        }
    }

    protected void handleHello(final boolean ack, final byte[] bytes, final int payloadAt, final int payloadSize) {
        if (ack) {
            acceptHelloAck(payloadSize);
        } else {
            acceptPeerHello(bytes, payloadAt, payloadSize);
        }
    }

    protected void handleServerAuth(final byte[] bytes, final int payloadAt, final int payloadSize) {
        if (authPending) {
            connectionError();
        } else {
            timers.authWaitEnded();
            final int mechanismLength = payloadSize == 0 ? 0 : bytes[payloadAt] & 0xFF;
            if (mechanismLength < 1
                    || mechanismLength > EndpointConfig.MAX_AUTH_MECH_LEN
                    || payloadSize < 1 + mechanismLength) {
                connectionError();
            } else {
                acceptServerMechanism(bytes, payloadAt, payloadSize, mechanismLength);
            }
        }
    }

    public long request(final int type, final byte[] payload, final long deadlineMs, final byte[] extensions) {
        if (deadlineMs < 0) {
            throw new IllegalArgumentException("deadlineMs는 음수일 수 없다: " + deadlineMs);
        }
        if (extensions.length > MAX_EXT_LEN
                || scanExtensions(extensions, 0, extensions.length, 0) != Extensions.VALID) {
            throw new IllegalArgumentException("요청 확장 영역이 규격 2.4절을 어긴다");
        }
        return requestUntil(type, payload, deadlineMs == 0 ? null : Deadlines.plus(now, deadlineMs), extensions);
    }

    protected long requestUntil(final int type, final byte[] payload, final @Nullable Long deadlineAt) {
        return requestUntil(type, payload, deadlineAt, NO_BYTES);
    }

    protected void openAuthGate() {
        phase.authGatePassed();
        while (true) {
            final DeferredPing ping = deferredPings.peekFirst();
            final long ticket = ledger.firstQueuedTicket();
            final OwnRequestLedger.Admission admission =
                    ledger.openQueued(ping == null ? Long.MAX_VALUE : ping.beforeTicket, peerFrameLimit);
            if (admission == OwnRequestLedger.Admission.NONE) {
                if (ping == null) {
                    return;
                }
                releaseDeferredPing(ping);
            } else {
                admitQueued(ticket, admission);
            }
        }
    }
}
