package io.github.ppzxc.strand.core.internal;

import java.util.HashSet;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

/** Request entry and authentication completion. */
@NullMarked
public class EndpointRequests extends EndpointAuthGate {

    protected EndpointRequests(final boolean server, final EndpointConfig config) {
        super(server, config);
    }

    public long request(final int type, final byte[] payload) {
        return requestUntil(type, payload, null);
    }

    public long request(final int type, final byte[] payload, final long deadlineMs) {
        if (deadlineMs < MIN_DEADLINE_MS) {
            throw new IllegalArgumentException("deadlineMs는 1 이상이어야 한다: " + deadlineMs);
        }
        return requestUntil(type, payload, Deadlines.plus(now, deadlineMs));
    }

    public void completeAuthentication(final long authenticationId, final AuthDecision decision) {
        completeAuthentication(authenticationId, decision, OptionalLong.empty());
    }

    public void completeAuthentication(
            final long authenticationId, final AuthDecision decision, final OptionalLong credentialTtl) {
        Objects.requireNonNull(decision, "decision");
        Objects.requireNonNull(credentialTtl, "credentialLifetime");
        if (credentialTtl.isPresent() && !EndpointConfig.isUnsigned32(credentialTtl.getAsLong())) {
            throw new IllegalArgumentException("credentialLifetime은 부호 없는 32비트 정수여야 한다: " + credentialTtl.getAsLong());
        }
        if (authenticationId != AUTHENTICATION_ID || !authPending || !phase.isActive()) {
            return;
        }
        authPending = false;
        finishAuthentication(decision, credentialTtl);
    }

    protected void finishAuthentication(final AuthDecision decision, final OptionalLong credentialTtl) {
        if (phase.isActive()) {
            if (decision == AuthDecision.PASS) {
                send(Frames.authAck(credentialTtl));
                openAuthGate();
            } else {
                connectionError(decision == AuthDecision.REJECT ? ErrorCode.UNAUTHENTICATED : ErrorCode.INTERNAL_ERROR);
            }
        }
    }

    protected void handleClientAuthAck(final byte[] bytes, final int payloadAt, final int payloadSize) {
        if (payloadSize % AUTH_ACK_SIZE == 0) {
            final Set<Integer> seen = new HashSet<>();
            final OptionalLong[] lifetimeBox = {OptionalLong.empty()};
            boolean valid = true;
            for (int at = payloadAt; at < payloadAt + payloadSize && valid; at += AUTH_ACK_SIZE) {
                if (!acceptAuthParam(bytes, seen, lifetimeBox, at)) {
                    connectionError();
                    valid = false;
                }
            }
            final OptionalLong lifetime = lifetimeBox[0];
            if (valid) {
                timers.ackReceived(LivenessTimers.Kind.AUTH, null);
                events.add(Event.authenticated(lifetime));
                openAuthGate();
            }
        } else {
            connectionError();
        }
    }

    protected void handleAuth(final byte[] bytes, final int payloadAt, final int payloadSize) {

        if (serverSide) {
            handleServerAuth(bytes, payloadAt, payloadSize);
        } else {
            handleClientAuthAck(bytes, payloadAt, payloadSize);
        }
    }

    protected void dispatchAdmitted(
            final byte[] bytes,
            final int off,
            final int size,
            final int type,
            final long streamId,
            final boolean ack,
            final ConnectionPhase.Admission admission) {
        if (admission == ConnectionPhase.Admission.CONNECTION_ERROR) {
            connectionError();
        } else {
            final int payloadAt = off + Frames.HEADER_SIZE;
            final int payloadSize = size - Frames.HEADER_SIZE;
            if (type == FrameType.HELLO) {
                handleHello(ack, bytes, payloadAt, payloadSize);
            } else if (type == FrameType.PING) {
                handlePing(ack, bytes, payloadAt, payloadSize);
            } else if (type == FrameType.RESET) {
                handleReset(streamId, bytes, payloadAt, payloadSize);
            } else if (type == FrameType.AUTH) {
                handleAuth(bytes, payloadAt, payloadSize);
            }
        }
    }
}
