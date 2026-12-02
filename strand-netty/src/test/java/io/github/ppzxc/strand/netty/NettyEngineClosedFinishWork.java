package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyEngineClosedFinishWork {
    static final long LIMIT_MS = 5000;
    static final long ACK_TIMEOUT_MS = 1000;
    static final long IDLE_INTERVAL_MS = 3000;
    static final long UNRESPONSIVE_CODE = 6;
    static final long PLENTY = 1_000_000;

    @Nullable
    NettyEngineRig rig;
}
