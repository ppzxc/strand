package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyRealRigWork4 extends NettyRealRigWork3 {
    void awaitServerHandler() throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            final RequestHandle probe = connection.request(Request.of(AppFixture.TYPE, emptyPayload()));
            IncomingRequest request = null;
            final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
            while (request == null && !probe.result().isDone() && System.nanoTime() < limit) {
                request = received.poll(5, TimeUnit.MILLISECONDS);
            }
            if (request != null) {
                request.respond(Status.OK, emptyPayload());
            }
            awaitTrue(() -> probe.result().isDone());
            if (request != null) {
                return;
            }
        }
        throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
    }

    void awaitStalls(final long count) throws InterruptedException {
        awaitTrue(() -> recording.stallCount() >= count);
    }

    RequestResult resultOf(final RequestHandle handle)
            throws InterruptedException, ExecutionException, TimeoutException {
        return result(handle.result());
    }
}
