package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import io.github.ppzxc.strand.nio.internal.SerialExecutor;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ConnectionEngineAttemptTest {

    private final AppFixture fixture = AppFixture.plain();
    private final ConnectAttemptState attempt = new ConnectAttemptState();
    private final CompletableFuture<PreparationFailure> failure = new CompletableFuture<>();

    @AfterEach
    void tearDown() {
        fixture.close();
    }

    private NioStrandConnection silentPeerConnection() {
        final OwnerBudgets owner = new OwnerBudgets(fixture.limits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.limits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_MAX_FRAME_SIZE, null);
        assertThat(ConnectionEngine.admit(budgets, space)).isNull();
        final InMemoryPassage passage = InMemoryPassage.streams().first();
        final ConnectionParams params = new ConnectionParams(
                ConnectionParams.Role.CLIENT,
                EndpointConfig.defaults().maxConcurrentStreams(8),
                remaining -> passage,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 1),
                new SerialExecutor(fixture.executor),
                fixture.executor,
                budgets,
                space,
                EndpointConfig.DEFAULT_MAX_FRAME_SIZE,
                System.nanoTime() + TimeUnit.MINUTES.toNanos(5),
                TimeUnit.SECONDS.toNanos(5),
                64L << 20,
                System::nanoTime,
                new ConnectionParams.PreparationObserver() {
                    @Override
                    public void ready(NioStrandConnection connection) {}

                    @Override
                    public void failed(final PreparationFailure value) {
                        failure.complete(value);
                    }
                },
                null,
                null,
                null);
        params.attempt = attempt;
        return new NioStrandConnection(params);
    }

    @Test
    void aCancelAcceptedBeforeTheEngineStartsIsDeliveredWhenTheEngineIsBound() throws Exception {
        final NioStrandConnection connection = silentPeerConnection();
        assertThat(attempt.cancel()).isTrue();

        connection.start();

        assertThat(failure.get(15, TimeUnit.SECONDS).cause()).isInstanceOf(ConnectionAttemptCancelledException.class);
        connection.abort();
    }

    @Test
    void anOwnerShutdownCloseCancelsThePreparingAttempt() throws Exception {
        final NioStrandConnection connection = silentPeerConnection();
        connection.start();

        connection.shutdownClose();

        assertThat(attempt.cancelRequested()).isTrue();
        assertThat(failure.get(15, TimeUnit.SECONDS).cause()).isInstanceOf(ConnectionAttemptCancelledException.class);
        connection.abort();
    }

    @Test
    void anOwnerShutdownAbortCancelsThePreparingAttempt() throws Exception {
        final NioStrandConnection connection = silentPeerConnection();
        connection.start();

        connection.shutdownAbort();

        assertThat(attempt.cancelRequested()).isTrue();
        assertThat(failure.get(15, TimeUnit.SECONDS).cause()).isNotNull();
        connection.abort();
    }
}
