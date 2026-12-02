package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyWebSocketTlsWork {
    final TrackedResources closeables = new TrackedResources();

    static RequestResult probe(final AppFixture fixture, final NettyStrandConnection connection)
            throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(connection
                .request(Request.of(AppFixture.TYPE, new byte[] {4, 2}))
                .result());
    }
}
