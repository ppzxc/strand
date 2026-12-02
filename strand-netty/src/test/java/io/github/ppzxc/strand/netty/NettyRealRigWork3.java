package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyRealRigWork3 extends NettyRealRigWork2 implements AutoCloseable {
    long serverCurrentUsage(final Resource resource) {
        return server.resourceUsage(resource).current();
    }

    long serverHighWater(final Resource resource) {
        return server.resourceUsage(resource).highWater();
    }

    CloseNotice closeNotice() throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(connection.closed());
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(result);
    }

    static void awaitTrue(final BooleanSupplier condition) throws InterruptedException {
        NettyRig.awaitTrue(condition);
    }

    long used(final Resource resource) {
        return connection.resourceUsage(resource).current();
    }

    long highWater(final Resource resource) {
        return connection.resourceUsage(resource).highWater();
    }

    @Override
    public void close() {
        if (connection != null) {
            connection.abort();
        }
        if (relay != null) {
            relay.close();
        }
        if (listener != null) {
            listener.close();
        }
        if (fixture != null) {
            fixture.close();
        }
    }

    static byte[] emptyPayload() {
        return new byte[0];
    }

    boolean isDone(final RequestHandle handle) {
        return handle.result().isDone();
    }
}
