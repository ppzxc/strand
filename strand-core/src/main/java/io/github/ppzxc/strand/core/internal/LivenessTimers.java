package io.github.ppzxc.strand.core.internal;

import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;
import org.jspecify.annotations.Nullable;

final class LivenessTimers extends LivenessClock {

    static final long NO_WAIT = 0;

    static final long NO_ROUND_TRIP = -1;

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
    private final Map<Long, PendingWait> waits = new LinkedHashMap<>();

    private long lastId = NO_WAIT;

    private static final class PendingWait {
        final Kind kind;

        final byte @Nullable [] payload;

        boolean started;
        long deadline;
        long startedNanos;

        boolean matches(final Kind expectedKind, final byte @Nullable [] expectedPayload) {
            return kind == expectedKind && Arrays.equals(payload, expectedPayload);
        }

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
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
            wait.startedNanos = elapsedNanos;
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
                    measureRoundTrip(wait);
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

    private void measureRoundTrip(final PendingWait ping) {
        if (ping.started) {
            roundTripNanos = elapsedNanos - ping.startedNanos;
        }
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
