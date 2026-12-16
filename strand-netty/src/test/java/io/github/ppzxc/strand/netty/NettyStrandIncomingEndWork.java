package io.github.ppzxc.strand.netty;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

@SuppressWarnings("NullAway.Init")
class NettyStrandIncomingEndWork {
    static final int FIRST_COUNT = 1;

    AppFixture fixture;

    PeerLink peer;

    final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();

    static void requireFirstHandler(final AtomicInteger started) {
        if (started.incrementAndGet() != FIRST_COUNT) {
            throw new AssertionError("handler started more than once");
        }
    }
}
