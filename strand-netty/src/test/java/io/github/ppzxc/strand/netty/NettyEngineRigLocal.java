package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

final class NettyEngineRigLocal {
    private final NettyStrandConnection active;
    private final AppFixture fixture;
    private final OwnerBudgets owner;

    NettyEngineRigLocal(final NettyStrandConnection connection, final AppFixture fixture, final OwnerBudgets owner) {
        this.active = connection;
        this.fixture = fixture;
        this.owner = owner;
    }

    NettyStrandConnection connection() {
        return active;
    }

    RequestHandle request(final Request request) {
        return active.request(request);
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        return active.request(request, options);
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(result);
    }

    CloseNotice closeNotice() throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(active.closed());
    }

    boolean closed() {
        return active.closed().isDone();
    }

    void closeConnection() {
        active.close();
    }

    long used(final Resource resource) {
        return active.resourceUsage(resource).current();
    }

    long ownerUsage(final Resource resource) {
        return owner.usage(resource).current();
    }
}
