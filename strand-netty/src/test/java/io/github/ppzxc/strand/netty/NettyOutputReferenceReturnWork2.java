package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NettyOutputReferenceReturnWork2 extends NettyOutputReferenceReturnWork {
    @AfterEach
    void tearDown() throws IOException {
        if (server != null) {
            server.close();
        }
    }

    IncomingRequest receiveOne(final BlockingQueue<IncomingRequest> received)
            throws InterruptedException, ExecutionException, TimeoutException {
        server.peerRequest(new byte[] {1});
        final IncomingRequest request = received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).isNotNull();
        return request;
    }
}
