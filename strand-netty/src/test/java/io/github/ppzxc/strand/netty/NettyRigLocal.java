package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

final class NettyRigLocal {
    private final NettyStrandConnection connection;
    private final AppFixture fixture;

    NettyRigLocal(final NettyStrandConnection connection, final AppFixture fixture) {
        this.connection = connection;
        this.fixture = fixture;
    }

    RequestHandle request(final Request request) {
        return connection.request(request);
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        return connection.request(request, options);
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(result);
    }

    long used(final Resource resource) {
        return connection.resourceUsage(resource).current();
    }

    CloseNotice closeNotice() throws InterruptedException, ExecutionException, TimeoutException {
        return result(connection.closed());
    }

    long highWater(final Resource resource) {
        return connection.resourceUsage(resource).highWater();
    }

    boolean isDone(final RequestHandle handle) {
        return handle.result().isDone();
    }

    RequestResult resultOf(final RequestHandle handle)
            throws InterruptedException, ExecutionException, TimeoutException {
        return result(handle.result());
    }

    void abortConnection() {
        connection.abort();
    }
}
