package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class NettyOutputReferenceReturnSupport {

    static final byte[] BODY = new byte[200];

    private NettyOutputReferenceReturnSupport() {}

    static IncomingRequest receiveOne(final NettyServerRig server, final BlockingQueue<IncomingRequest> received)
            throws InterruptedException, ExecutionException, TimeoutException {
        server.peerRequest(new byte[] {1});
        final IncomingRequest request = received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).isNotNull();
        return request;
    }
}
