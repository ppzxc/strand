package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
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
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@SuppressWarnings({"PMD.LoosePackageCoupling"})
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally exercises NIO implementation types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class ConnectionEngineAttemptTest {
    private final AppFixture fixture = AppFixtureFactory.plain();
    private final ConnectAttemptState attempt = new ConnectAttemptState();
    private final CompletableFuture<PreparationFailure> failure = new CompletableFuture<>();

    @AfterEach
    void tearDown() {
        fixture.close();
    }

    @SuppressWarnings({"PMD.CloseResource", "PMD.LawOfDemeter"})
    @PolicyException(
            rule = "PMD.CloseResource",
            reason = "The returned connection owns the passage and each test aborts that connection after use.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "This test injects ConnectAttemptState into params to exercise cancellation before engine binding.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private NioStrandConnection silentPeerConnection() {
        final OwnerBudgets owner = new OwnerBudgets(fixture.resourceLimits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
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
                EndpointConfig.DEFAULT_FRAME_SIZE,
                System.nanoTime() + TimeUnit.MINUTES.toNanos(5),
                TimeUnit.SECONDS.toNanos(5),
                64L << 20,
                System::nanoTime,
                new ConnectionParams.PreparationObserver() {
                    @Override
                    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
                    @PolicyException(
                            rule = "PMD.UncommentedEmptyMethodBody",
                            reason =
                                    "This test intentionally ignores the ready callback; comments on package-private test code are forbidden.",
                            approvedBy = "ppzxc (#512)",
                            reviewBy = "2027-02-23")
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
