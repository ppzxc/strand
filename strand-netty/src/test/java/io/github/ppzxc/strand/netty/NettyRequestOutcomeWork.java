package io.github.ppzxc.strand.netty;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

class NettyRequestOutcomeWork {
    static final Duration DEADLINE = Duration.ofMillis(10);
    static final byte[] BODY = new byte[200];

    @Nullable
    NettyRig rig;
}
