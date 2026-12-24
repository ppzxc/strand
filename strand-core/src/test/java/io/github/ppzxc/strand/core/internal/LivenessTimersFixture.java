package io.github.ppzxc.strand.core.internal;

import io.github.ppzxc.strand.core.internal.LivenessTimers.Kind;

final class LivenessTimersFixture {

    private LivenessTimersFixture() {}

    static byte[] ping(final int tag) {
        return new byte[] {0, 0, 0, 0, 0, 0, 0, (byte) tag};
    }

    static long await(final LivenessTimers timers, final Kind kind) {
        return timers.await(kind, kind == Kind.PING ? ping(1) : null);
    }
}
