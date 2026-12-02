package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NettyRealTransportOutcomeWork2 extends NettyRealTransportOutcomeWork {
    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    RequestHandle send(final byte[] body) {
        return rig.request(Request.of(AppFixture.TYPE, body));
    }

    RequestHandle send(final byte[] body, final Duration deadline) {
        return rig.request(Request.of(AppFixture.TYPE, body), RequestOptions.deadlineAfter(deadline));
    }

    static RequestResult await(final RequestHandle handle)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRealRig.awaitTrue(() -> handle.result().isDone());
        return handle.result().resultNow();
    }

    IncomingRequest takeReceived() throws InterruptedException, ExecutionException, TimeoutException {
        final IncomingRequest request = rig.pollReceived(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).as("서버가 요청을 받았다").isNotNull();
        return request;
    }

    static void awaitEnded(final IncomingRequest request)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRealRig.awaitTrue(() -> request.ended().isDone());
    }
}
