package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Result;
import io.netty.util.concurrent.Future;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class AppFixtureWork2 extends AppFixtureWork {
    AppFixtureWork2(
            final ResourceLimits limits, final NettySecurity serverSecurity, final NettySecurity clientSecurity) {
        super(limits, serverSecurity, clientSecurity);
    }

    long resolveTaskLimit() {
        final ResourceLimits configuredLimits = resourceLimits;
        final OwnerLimits ownerLimits = configuredLimits.perOwner();
        return ownerLimits.get(Resource.RESOLVE_TASKS);
    }

    static ResourceLimits limits(
            final long perConnection, final long owner, final long connections, final NettySecurity security) {
        final AppFixture.LimitSpec spec =
                new AppFixture.LimitSpec().perConnection(perConnection).connections(connections);
        spec.owner = owner;
        return spec.build(security);
    }

    NettyStrandServer.Builder serverBuilder() {
        return NettyStrandServer.builder()
                .eventLoopGroup(group)
                .executor(executor)
                .resourceLimits(resourceLimits)
                .preparationDeadline(Duration.ofSeconds(10))
                .shutdownGrace(Duration.ofSeconds(1))
                .shutdownDeadline(Duration.ofSeconds(5))
                .maxFrameSize(maxFrameSize)
                .security(serverSecurity);
    }

    NettyStrandClient.Builder clientBuilder() {
        return NettyStrandClient.builder()
                .eventLoopGroup(group)
                .executor(executor)
                .resourceLimits(resourceLimits)
                .preparationDeadline(Duration.ofSeconds(10))
                .shutdownGrace(Duration.ofSeconds(1))
                .shutdownDeadline(Duration.ofSeconds(5))
                .maxFrameSize(maxFrameSize)
                .security(clientSecurity);
    }

    static InetSocketAddress loopback(final Listener listener) {
        return new InetSocketAddress(
                InetAddress.getLoopbackAddress(), ((InetSocketAddress) listener.localAddress()).getPort());
    }

    static InetSocketAddress anyLoopback() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
    }

    static <T> CompletableFuture<T> completionOf(final Future<T> future) {
        final CompletableFuture<T> result = new CompletableFuture<>();
        future.addListener(done -> {
            if (done.isSuccess()) {
                result.complete(future.getNow());
            } else {
                result.completeExceptionally(done.cause());
            }
        });
        return result;
    }

    <T> CompletableFuture<T> resultFuture(final Result<T> result) {
        return result.toCompletionStage(pool).toCompletableFuture();
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return result.toCompletionStage(pool).toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    boolean poolIsShutdown() {
        return pool.isShutdown();
    }
}
