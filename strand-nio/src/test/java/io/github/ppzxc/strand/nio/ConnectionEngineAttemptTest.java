package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.ErrorCode;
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
import java.util.function.Consumer;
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
        final InMemoryPassage passage =
                closeables.track(InMemoryPassage.streams().first());
        return connection(role, remaining -> {
            whileOpening.run();
            return passage;
        });
    }

    private NioStrandConnection connection(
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
    void aCancelAcceptedWhileThePeersLastAnswerIsStillUnreadFailsTheAttemptAsCancelled()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        expectCancelledWhenTheEngineReadsAfterTheCancel(EngineRigPeerWire::pump, CloseNotice.Kind.DISCONNECTED);
    }

    @Test
    void aCancelAcceptedWhileThePeersCloseIsStillUnreadFailsTheAttemptAsCancelled()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        expectCancelledWhenTheEngineReadsAfterTheCancel(
                peer -> {
                    peer.close(ErrorCode.INTERNAL_ERROR);
                    peer.pump();
                    peer.hangup();
                },
                CloseNotice.Kind.ERROR_CLOSE);
    }

    private void expectCancelledWhenTheEngineReadsAfterTheCancel(
            final Consumer<EngineRigPeerWire> peerAction, final CloseNotice.Kind closed)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final InMemoryPassage.PassagePair pair = InMemoryPassage.streams();
        final InMemoryPassage passage = closeables.track(pair.first()).manualTime();
        final EngineRigGatedPassage gate = new EngineRigGatedPassage(passage);
        final EngineRigPeerWire peer = new EngineRigPeerWire(pair.second(), Endpoint.server(EndpointConfig.defaults()));
        final NioStrandConnection connection = connection(ConnectionParams.Role.CLIENT, remaining -> gate);
        connection.start();
        InMemoryPassage.awaitQuiescence(passage);
        peer.pump();
        InMemoryPassage.awaitQuiescence(passage);
        gate.closeGate();
        peerAction.accept(peer);

        softly.assertThat(attempt.cancel()).isTrue();
        gate.openGate();

        softly.assertThat(failure.get(15, TimeUnit.SECONDS).cause())
                .isInstanceOf(ConnectionAttemptCancelledException.class);
        softly.assertThat(fixture.result(connection.closed()).kind()).isEqualTo(closed);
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
