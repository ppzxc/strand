package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyEngineReadPauseWork {
    static final int PING_TYPE = 0x0002;
    static final int HEADER = 20;
    static final int MAX_FRAME_SIZE = 16_384;
    static final long UNRESPONSIVE_CODE = 6;
    static final long ACK_TIMEOUT_MS = 1000;
    static final long IDLE_INTERVAL_MS = 3000;
    static final long FINISH_MS = 100;
    static final int PING_FRAME = HEADER + 8;
    static final int FLOOD_SIZE = 20_000;
    static final long PLENTY = 100_000_000;
    static final int SOCKET_SLACK = 1500;

    @Nullable
    NettyEngineRig rig;
}
