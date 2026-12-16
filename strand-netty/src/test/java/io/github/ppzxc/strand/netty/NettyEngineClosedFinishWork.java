package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

@SuppressWarnings("NullAway.Init")
class NettyEngineClosedFinishWork {
    static final long LIMIT_MS = 5000;
    static final long ACK_TIMEOUT_MS = 1000;
    static final long IDLE_INTERVAL_MS = 3000;
    static final long UNRESPONSIVE_CODE = 6;
    static final long PLENTY = 1_000_000;

    @SuppressFBWarnings(
            value = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            justification =
                    "Each test assigns this rig before helper use; SpotBugs does not model JUnit's per-test lifecycle.")
    NettyEngineRig rig;
}
