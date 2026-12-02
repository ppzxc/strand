package io.github.ppzxc.strand.core.internal;

import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class LivenessTimers extends LivenessClock {

    static final long NO_WAIT = 0;

    static final int PING_PAYLOAD_SIZE = 8;

    static final byte[] NO_PING = new byte[0];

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

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Timer waits are connection-owned ordered state on Endpoint's serialized command stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, PendingWait> waits = new LinkedHashMap<>();

    private long lastId = NO_WAIT;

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
        super(ackTimeoutMs, authTimeoutMs, idleIntervalMs);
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

    Expiry expiry(final long now) {
        final Expiry expiry;
        if (ended) {
            expiry = Expiry.NONE;
        } else if (authDeadlinePassed(now)) {
            expiry = Expiry.UNAUTHENTICATED;
        } else if (unackedPassed(now)) {
            expiry = Expiry.UNRESPONSIVE;
        } else {
            expiry = Expiry.NONE;
        }
        return expiry;
    }

    OptionalLong nextAt(final boolean mayIdlePing) {
        long earliest = Long.MAX_VALUE;
        boolean found = false;
        if (!ended) {
            if (authWaiting) {
                earliest = Deadlines.after(authDeadlineAt);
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
            if (includeIdle(mayIdlePing)) {
                earliest = Math.min(earliest, Deadlines.plus(lastReceivedAt, idleIntervalMs));
                found = true;
            }
        }
        return found ? OptionalLong.of(earliest) : OptionalLong.empty();
    }

    void clear() {
        ended = true;
        authWaiting = false;
        unsentIdleId = NO_WAIT;
        waits.clear();
        pingCount = 0;
    }

    private boolean unackedPassed(final long now) {
        boolean passed = unsentIdleId != NO_WAIT && now > Deadlines.plus(unsentSince, ackTimeoutMs);
        for (final PendingWait wait : waits.values()) {
            if (wait.started && now > wait.deadline) {
                passed = true;
                break;
            }
        }
        return passed;
    }

    private boolean includeIdle(final boolean mayIdlePing) {
        return mayIdlePing && idleIntervalMs > 0 && !hasPing();
    }
}
