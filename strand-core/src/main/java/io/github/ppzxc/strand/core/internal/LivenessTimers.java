package io.github.ppzxc.strand.core.internal;

import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class LivenessTimers {

    static final long NO_WAIT = 0;

    enum Kind {
        HELLO,
        AUTH,
        PING
    }

    enum Expiry {
        NONE,

        UNAUTHENTICATED,

        UNRESPONSIVE
    }

    private static final int PING_PAYLOAD_SIZE = 8;
    private static final byte[] NO_PING = new byte[0];

    private final long ackTimeoutMs;
    private final long authTimeoutMs;
    private final long idleIntervalMs;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Timer waits are connection-owned ordered state on Endpoint's serialized command stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, PendingWait> waits = new LinkedHashMap<>();

    private int pingCount;
    private long lastId = NO_WAIT;
    private @Nullable Long authDeadline;
    private long unsentIdleId = NO_WAIT;
    private long unsentSince;
    private boolean ended;
    private long lastReceivedAt;
    private long idlePingCount;

    private static final class PendingWait {
        final Kind kind;

        final byte @Nullable [] payload;

        boolean started;
        long deadline;

        boolean matches(final Kind expectedKind, final byte @Nullable [] expectedPayload) {
            return kind == expectedKind && Arrays.equals(payload, expectedPayload);
        }

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "The timer retains Endpoint.ping()'s owned copy only to match its acknowledgement.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        PendingWait(final Kind kind, final byte @Nullable [] payload) {
            this.kind = kind;
            this.payload = payload;
        }
    }

    LivenessTimers(final long ackTimeoutMs, final long authTimeoutMs, final long idleIntervalMs) {
        this.ackTimeoutMs = ackTimeoutMs;
        this.authTimeoutMs = authTimeoutMs;
        this.idleIntervalMs = idleIntervalMs;
    }

    void authWaitStarted(final long now) {
        authDeadline = now + authTimeoutMs;
    }

    void authWaitEnded() {
        authDeadline = null;
    }

    void frameReceived(final long now) {
        lastReceivedAt = now;
    }

    long await(final Kind kind, final byte @Nullable [] payload) {
        lastId++;
        final long waitId = lastId;
        waits.put(waitId, new PendingWait(kind, payload));
        if (kind == Kind.PING) {
            pingCount++;
        }
        return waitId;
    }

    void idlePingQueued(final long waitId, final long now) {
        unsentIdleId = waitId;
        unsentSince = now;
    }

    void outputProgressed(final long now) {
        if (unsentIdleId != NO_WAIT) {
            unsentSince = now;
        }
    }

    void started(final long waitId, final long now) {
        if (waitId == unsentIdleId) {
            unsentIdleId = NO_WAIT;
        }
        final PendingWait wait = waits.get(waitId);
        if (wait != null && !wait.started) {
            wait.started = true;
            wait.deadline = now + ackTimeoutMs;
        }
    }

    void ackReceived(final Kind kind, final byte @Nullable [] payload) {
        for (final Iterator<Map.Entry<Long, PendingWait>> it = waits.entrySet().iterator(); it.hasNext(); ) {
            final Map.Entry<Long, PendingWait> entry = it.next();
            final PendingWait wait = entry.getValue();
            if (wait.matches(kind, payload)) {
                it.remove();
                if (entry.getKey() == unsentIdleId) {
                    unsentIdleId = NO_WAIT;
                }
                if (kind == Kind.PING) {
                    pingCount--;
                }
                return;
            }
        }
    }

    boolean hasPing() {
        return pingCount > 0;
    }

    Expiry expiry(final long now) {
        Expiry expiry = Expiry.NONE;
        if (!ended) {
            if (authDeadline != null && now > authDeadline) {
                expiry = Expiry.UNAUTHENTICATED;
            } else {
                for (final PendingWait wait : waits.values()) {
                    if (wait.started && now > wait.deadline) {
                        expiry = Expiry.UNRESPONSIVE;
                        break;
                    }
                }
                if (expiry == Expiry.NONE
                        && unsentIdleId != NO_WAIT
                        && now > Deadlines.plus(unsentSince, ackTimeoutMs)) {
                    expiry = Expiry.UNRESPONSIVE;
                }
            }
        }
        return expiry;
    }

    OptionalLong nextAt(final boolean mayIdlePing) {
        long earliest = Long.MAX_VALUE;
        boolean found = false;
        if (!ended) {
            if (authDeadline != null) {
                earliest = Deadlines.after(authDeadline);
                found = true;
            }
            for (final PendingWait wait : waits.values()) {
                if (wait.started) {
                    earliest = Math.min(earliest, Deadlines.after(wait.deadline));
                    found = true;
                }
            }
            if (unsentIdleId != NO_WAIT) {
                earliest = Math.min(earliest, Deadlines.after(Deadlines.plus(unsentSince, ackTimeoutMs)));
                found = true;
            }
            if (mayIdlePing && idleIntervalMs > 0 && !hasPing()) {
                earliest = Math.min(earliest, Deadlines.plus(lastReceivedAt, idleIntervalMs));
                found = true;
            }
        }
        return found ? OptionalLong.of(earliest) : OptionalLong.empty();
    }

    byte[] idlePing(final long now) {
        byte[] result = NO_PING;
        if (!ended && idleIntervalMs > 0 && now - lastReceivedAt >= idleIntervalMs && !hasPing()) {
            final byte[] payload = new byte[PING_PAYLOAD_SIZE];
            for (int i = PING_PAYLOAD_SIZE - 1; i >= 0; i--) {
                payload[i] = (byte) (idlePingCount >>> (8 * (PING_PAYLOAD_SIZE - 1 - i)));
            }
            idlePingCount++;
            result = payload;
        }
        return result;
    }

    void clear() {
        ended = true;
        authDeadline = null;
        unsentIdleId = NO_WAIT;
        waits.clear();
        pingCount = 0;
    }
}
