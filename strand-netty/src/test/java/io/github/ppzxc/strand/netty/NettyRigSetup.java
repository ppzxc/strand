package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import java.net.InetSocketAddress;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class NettyRigSetup {
    private final NettyRig.LimitedChannel channel;
    private final ConnectionParams params;
    private final CompletableFuture<NettyStrandConnection> ready;
    private final OwnerBudgets owner;
    private final InetSocketAddress target;
    private final long resolveTaskLimit;
    private final AppFixture fixture;
    private final NettyStrandConnection activeConnection;

    NettyRigSetup(
            final NettyRig.LimitedChannel channel,
            final ConnectionParams params,
            final CompletableFuture<NettyStrandConnection> ready,
            final OwnerBudgets owner,
            final InetSocketAddress target,
            final long resolveTaskLimit,
            final AppFixture fixture,
            final NettyStrandConnection connection) {
        this.channel = channel;
        this.params = params;
        this.ready = ready;
        this.owner = owner;
        this.target = target;
        this.resolveTaskLimit = resolveTaskLimit;
        this.fixture = fixture;
        this.activeConnection = connection;
    }

    NettyRig.LimitedChannel transportChannel() {
        return channel;
    }

    CompletableFuture<NettyStrandConnection> readiness() {
        return ready;
    }

    NettyStrandConnection connection() {
        return activeConnection;
    }

    RequestHandle request(final Request request) {
        return activeConnection.request(request);
    }

    long ownerUsed(final Resource resource) {
        return owner.usage(resource).current();
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(result);
    }

    void bindAttempt(final ConnectAttemptState state) {
        params.bindAttemptState(state);
    }

    InetSocketAddress unresolvedTargetWithNoResolveCapacity(final String host) {
        if (!owner.tryReserve(Resource.RESOLVE_TASKS, resolveTaskLimit)) {
            throw new AssertionError("예약하지 못했다");
        }
        return InetSocketAddress.createUnresolved(host, target.getPort());
    }
}
