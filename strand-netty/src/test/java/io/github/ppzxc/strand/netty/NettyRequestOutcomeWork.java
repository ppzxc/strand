package io.github.ppzxc.strand.netty;

import java.time.Duration;

@SuppressWarnings("NullAway.Init")
class NettyRequestOutcomeWork {
    static final Duration DEADLINE = Duration.ofMillis(10);
    static final byte[] BODY = new byte[200];

    NettyRig rig;
}
