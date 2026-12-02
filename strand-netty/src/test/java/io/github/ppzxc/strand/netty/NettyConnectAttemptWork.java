package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyConnectAttemptWork {
    final TrackedResources closeables = new TrackedResources();

    static void requestEmpty(final NettyStrandConnection connection) {
        connection.request(Request.of(AppFixture.TYPE, new byte[0]));
    }
}
