package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Auth and idle deadlines owned by a connection's liveness timers. */
@NullMarked
class LivenessClock {

    final long ackTimeoutMs;

    final long authTimeoutMs;

    final long idleIntervalMs;

    int pingCount;

    boolean authWaiting;

    long authDeadlineAt;

    long unsentIdleId = LivenessTimers.NO_WAIT;

    long unsentSince;

    boolean ended;

    long lastReceivedAt;

    long idlePingCount;

    LivenessClock(final long ackTimeoutMs, final long authTimeoutMs, final long idleIntervalMs) {
        this.ackTimeoutMs = ackTimeoutMs;
        this.authTimeoutMs = authTimeoutMs;
        this.idleIntervalMs = idleIntervalMs;
    }

    void authWaitStarted(final long now) {
        authWaiting = true;
        authDeadlineAt = now + authTimeoutMs;
    }

    void authWaitEnded() {
        authWaiting = false;
    }

    void frameReceived(final long now) {
        lastReceivedAt = now;
    }

    void idlePingQueued(final long waitId, final long now) {
        unsentIdleId = waitId;
        unsentSince = now;
    }

    void outputProgressed(final long now) {
        if (unsentIdleId != LivenessTimers.NO_WAIT) {
            unsentSince = now;
        }
    }

    boolean hasPing() {
        return pingCount > 0;
    }

    byte[] idlePing(final long now) {
        byte[] result = LivenessTimers.NO_PING;
        if (!ended && idleIntervalMs > 0 && now - lastReceivedAt >= idleIntervalMs && !hasPing()) {
            final byte[] payload = new byte[LivenessTimers.PING_PAYLOAD_SIZE];
            for (int i = LivenessTimers.PING_PAYLOAD_SIZE - 1; i >= 0; i--) {
                payload[i] = (byte) (idlePingCount >>> (8 * (LivenessTimers.PING_PAYLOAD_SIZE - 1 - i)));
            }
            idlePingCount++;
            result = payload;
        }
        return result.clone();
    }

    boolean authDeadlinePassed(final long now) {
        return authWaiting && now > authDeadlineAt;
    }
}
