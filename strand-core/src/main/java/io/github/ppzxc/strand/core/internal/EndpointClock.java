package io.github.ppzxc.strand.core.internal;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.util.OptionalLong;

public class EndpointClock extends EndpointPing {

    private long expiredAt;

    protected EndpointClock(final boolean server, final EndpointConfig config) {
        super(server, config);
    }

    public void cancel(final long streamId) {
        endOwnRequest(ledger.cancelStream(streamId, Status.CANCELLED));
    }

    public void close(final int errorCode) {
        close(errorCode, "");
    }

    private void expire() {
        final LivenessTimers.Expiry expiry = timers.expiry(now);
        switch (expiry) {
            case UNAUTHENTICATED:
                connectionError(ErrorCode.UNAUTHENTICATED);
                break;
            case UNRESPONSIVE:
                connectionError(ErrorCode.UNRESPONSIVE);
                break;
            case NONE:
                expireRequests();
                if (credentialExpiry.passed(now)) {
                    closeForCredentialEnd(ErrorCode.NO_ERROR);
                }
                final byte[] idlePing = phase.mayIdlePing() ? timers.idlePing(now) : NO_BYTES;
                if (idlePing.length > 0) {
                    timers.idlePingQueued(sendPing(idlePing), now);
                }
                break;
        }
    }

    protected void connectionError() {
        connectionError(ErrorCode.PROTOCOL_ERROR);
    }

    @CanIgnoreReturnValue
    protected OwnRequestLedger.Admission refuseLocally(final long ticket, final OwnRequestLedger.Admission admission) {
        switch (admission) {
            case CLOSING:
            case STREAM_LIMIT:
                failLocally(ticket);
                break;
            case EXHAUSTED:
                failLocally(ticket);
                close(ErrorCode.NO_ERROR);
                break;
            default:
                break;
        }
        return admission;
    }

    protected void closeForCredentialEnd(final int errorCode) {
        if (!serverSide || !phase.hasPassedAuthGate()) {
            throw new IllegalStateException("자격 증명 종료 통지는 서버의 AUTH 관문 통과 뒤에만 가능하다");
        }
        if (!phase.isActive()) {
            return;
        }
        close(errorCode);
    }

    public void observeTime(final long elapsedNanos) {
        if (elapsedNanos < 0 || elapsedNanos < this.elapsedNanos) {
            throw new IllegalArgumentException("경과 나노초는 음수이거나 이전 값보다 작을 수 없다: " + elapsedNanos);
        }
        this.elapsedNanos = elapsedNanos;
        now = elapsedNanos / Deadlines.NANOS_PER_MILLI;
        timers.elapsedNanos = elapsedNanos;
    }

    public OptionalLong lastPingRoundTripNanos() {
        return timers.roundTripNanos == LivenessTimers.NO_ROUND_TRIP
                ? OptionalLong.empty()
                : OptionalLong.of(timers.roundTripNanos);
    }

    public void advanceTo(final long elapsedNanos) {
        observeTime(elapsedNanos);
        if (now > expiredAt && !phase.isEnded()) {
            expiredAt = now;
            expire();
        }
    }

    protected void rejectBadLength(final byte[] bytes, final int off) {
        if (Frames.typeOf(bytes, off) == FrameType.CLOSE) {
            phase.connectionFailed();
            conclude();
        } else {
            connectionError();
        }
    }
}
