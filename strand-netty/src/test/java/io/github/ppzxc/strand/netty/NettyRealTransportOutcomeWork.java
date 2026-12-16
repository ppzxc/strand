package io.github.ppzxc.strand.netty;

import java.time.Duration;

@SuppressWarnings("NullAway.Init")
class NettyRealTransportOutcomeWork {
    static final byte[] BIG = new byte[900 * 1024];
    static final byte[] SMALL = {1, 2, 3};
    static final Duration SHORT_DEADLINE = Duration.ofMillis(300);
    static final Duration LONG_DEADLINE = Duration.ofSeconds(3);
    static final long CANCEL_CODE = 4;

    NettyRealRig rig;
}
