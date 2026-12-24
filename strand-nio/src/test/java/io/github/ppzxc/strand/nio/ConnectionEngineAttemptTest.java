package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Resource;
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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ConnectionEngineAttemptTest {
    private final TrackedResources closeables = new TrackedResources();
    private final AppFixture fixture = closeables.track(AppFixtureFactory.plain());
    private final ConnectAttemptState attempt = new ConnectAttemptState();
    private final CompletableFuture<PreparationFailure> failure = new CompletableFuture<>();
    private final OwnerBudgets owner = new OwnerBudgets(fixture.resourceLimits);

    @AfterEach
    void tearDown() throws IOException {
        closeables.close();
    }

    private NioStrandConnection silentPeerConnection() {
        return silentPeerConnection(ConnectionParams.Role.CLIENT, () -> {});
    }

    private NioStrandConnection silentPeerConnection(final ConnectionParams.Role role, final Runnable whileOpening) {
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
        assertThat(ConnectionAdmission.admit(budgets, space)).isNull();
        final InMemoryPassage passage =
                closeables.track(InMemoryPassage.streams().first());
        final ConnectionParams params = new ConnectionParams(
                role,
                EndpointConfig.defaults().maxConcurrentStreams(8),
                remaining -> {
                    whileOpening.run();
                    return passage;
                },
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
                    public void ready(NioStrandConnection connection) {}

                    @Override
                    public void failed(final PreparationFailure value) {
                        failure.complete(value);
                    }
                },
                new ConnectionHandlers(null, null, credentials -> AuthenticationResult.accepted("peer")));
        params.useAttempt(attempt);
        return new NioStrandConnection(params);
    }

    @Test
    void aCancelAcceptedBeforeTheEngineStartsIsDeliveredWhenTheEngineIsBound()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NioStrandConnection connection = silentPeerConnection();
        softly.assertThat(attempt.cancel()).isTrue();

        connection.start();

        softly.assertThat(failure.get(15, TimeUnit.SECONDS).cause())
                .isInstanceOf(ConnectionAttemptCancelledException.class);
        connection.abort();
        softly.assertAll();
    }

    @Test
    void aCancelAcceptedWhileThePassageIsOpeningEndsTheConnectionAndReturnsItsSlots()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NioStrandConnection connection = silentPeerConnection(
                ConnectionParams.Role.CLIENT,
                () -> softly.assertThat(attempt.cancel()).isTrue());

        connection.start();

        softly.assertThat(failure.get(15, TimeUnit.SECONDS).cause())
                .isInstanceOf(ConnectionAttemptCancelledException.class);
        softly.assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(owner.usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        softly.assertThat(owner.usage(Resource.PREPARING_CONNECTIONS).current()).isZero();
        softly.assertAll();
    }

    @Test
    void anAbortWhileTheServerPassageIsOpeningEndsTheConnectionWithoutWaitingForThePeerOrTheDeadline()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final CompletableFuture<NioStrandConnection> opening = new CompletableFuture<>();
        final NioStrandConnection connection = silentPeerConnection(
                ConnectionParams.Role.SERVER, () -> opening.join().abort());
        opening.complete(connection);

        connection.start();

        softly.assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(owner.usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        softly.assertAll();
    }

    @Test
    void anOwnerShutdownCloseCancelsThePreparingAttempt()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NioStrandConnection connection = silentPeerConnection();
        connection.start();

        connection.shutdownClose();

        softly.assertThat(attempt.cancelRequested()).isTrue();
        softly.assertThat(failure.get(15, TimeUnit.SECONDS).cause())
                .isInstanceOf(ConnectionAttemptCancelledException.class);
        connection.abort();
        softly.assertAll();
    }

    @Test
    void anOwnerShutdownAbortCancelsThePreparingAttempt()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NioStrandConnection connection = silentPeerConnection();
        connection.start();

        connection.shutdownAbort();

        softly.assertThat(attempt.cancelRequested()).isTrue();
        softly.assertThat(failure.get(15, TimeUnit.SECONDS).cause()).isNotNull();
        connection.abort();
        softly.assertAll();
    }
}
