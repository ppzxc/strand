package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import io.github.ppzxc.strand.nio.internal.SerialExecutor;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;

class ConnectionEngineAttemptFixture {
    final TrackedResources closeables = new TrackedResources();
    final AppFixture fixture = closeables.track(AppFixtureFactory.plain());
    final ConnectAttemptState attempt = new ConnectAttemptState();
    final CompletableFuture<PreparationFailure> failure = new CompletableFuture<>();
    final OwnerBudgets owner = new OwnerBudgets(fixture.resourceLimits);

    @AfterEach
    void tearDown() throws IOException {
        closeables.close();
    }

    final NioStrandConnection silentPeerConnection() {
        return silentPeerConnection(ConnectionParams.Role.CLIENT, () -> {});
    }

    final NioStrandConnection silentPeerConnection(final ConnectionParams.Role role, final Runnable whileOpening) {
        final InMemoryPassage passage =
                closeables.track(InMemoryPassage.streams().first());
        return connection(role, remaining -> {
            whileOpening.run();
            return passage;
        });
    }

    final NioStrandConnection connection(
            final ConnectionParams.Role role, final ConnectionParams.PassageOpener opener) {
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
        assertThat(ConnectionAdmission.admit(budgets, space)).isNull();
        final ConnectionParams params = new ConnectionParams(
                role,
                EndpointConfig.defaults().maxConcurrentStreams(8),
                opener,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 1),
                new ConnectionRuntime(new SerialExecutor(fixture.executor), fixture.executor, budgets, space),
                new ConnectionTiming(
                        EndpointConfig.DEFAULT_FRAME_SIZE,
                        System.nanoTime() + TimeUnit.MINUTES.toNanos(5),
                        TimeUnit.SECONDS.toNanos(5),
                        64L << 20,
                        System::nanoTime),
                new ConnectionParams.PreparationObserver() {
                    @Override
                    public void ready(NioStrandConnection connection) {
                        failure.completeExceptionally(new AssertionError("연결이 준비됐다"));
                    }

                    @Override
                    public void failed(final PreparationFailure value) {
                        failure.complete(value);
                    }
                },
                new ConnectionHandlers(null, null, credentials -> AuthenticationResult.accepted("peer"), null));
        params.useAttempt(attempt);
        return new NioStrandConnection(params);
    }
}
