package io.github.ppzxc.strand.netty;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyStrandIncomingEndWork {
    static final int FIRST_COUNT = 1;

    @Nullable
    AppFixture fixture;

    @Nullable
    PeerLink peer;

    final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
}
