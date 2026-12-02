package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownDeadlineExceededException;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import io.github.ppzxc.strand.nio.internal.SerialExecutor;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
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
class OwnerShutdownBranchTest {
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

    private final AppFixture fixture = AppFixtureFactory.plain();
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void tearDown() {
        release.countDown();
        fixture.close();
    }

    private CommonSettings.Common common(
            final Duration grace, final Duration deadline, final LongSupplier clock, final OwnerBudgets owner) {
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
        return SettingsChecks.direct(
                        fixture.executor,
                        fixture.resourceLimits,
                        owner,
                        space,
                        NioSecurity.externallySecured(),
                        new SettingsChecks.DirectNumbers(
                                SECOND,
                                SECOND,
                                64L << 20,
                                EndpointConfig.DEFAULT_FRAME_SIZE,
                                8,
                                EndpointConfig.DEFAULT_IDLE_MS,
                                EndpointConfig.DEFAULT_ACK_MS),
                        grace,
                        deadline,
                        clock)
                .materialize();
    }

    private Listener listener(final ServerSocketChannel server, final CountDownLatch inAccept) {
        return new Listener(
                server,
                local(server),
                accepted -> {
                    inAccept.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    PassageFactory.closeQuietly(accepted);
                },
                fixture.executor,
                TimeUnit.SECONDS.toNanos(5));
    }

    private static SocketAddress local(final ServerSocketChannel server) {
        try {
            return server.getLocalAddress();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private NioStrandConnection connection(final CommonSettings.Common common, final OwnerBudgets owner) {
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final ConnectionParams params = new ConnectionParams(
                ConnectionParams.Role.CLIENT,
                EndpointConfig.defaults().maxConcurrentStreams(8),
                remaining -> {
                    throw new IOException("열지 않는다");
                },
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 1),
                new ConnectionRuntime(new SerialExecutor(fixture.executor), fixture.executor, budgets, common.space),
                new ConnectionTiming(
                        EndpointConfig.DEFAULT_FRAME_SIZE, Long.MAX_VALUE, SECOND, 64L << 20, System::nanoTime),
                new OwnerShutdownNoopPreparationObserver(),
                new ConnectionHandlers(null, null, null));
        return new NioStrandConnection(params);
    }

    @Test
    void nothingIsRecordedOnceShutdownHasStarted()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final LongSupplier clock = () -> 0;
        final OwnerBudgets owner = new OwnerBudgets(fixture.resourceLimits);
        final CommonSettings.Common common = common(Duration.ofSeconds(1), Duration.ofSeconds(2), clock, owner);
        final OwnerShutdown shutdown = common.newOwnerShutdown(null);
        softly.assertThat(shutdown.accepting()).isTrue();

        shutdown.shutdown().toCompletableFuture().get(15, TimeUnit.SECONDS);

        softly.assertThat(shutdown.accepting()).isFalse();
        softly.assertThat(shutdown.register(connection(common, owner))).isFalse();
        try (ServerSocketChannel server = ServerSocketChannel.open()) {
            server.bind(AppFixtureSupport.anyLoopback());
            final Listener listener = listener(server, new CountDownLatch(1));
            softly.assertThat(shutdown.register(listener)).isFalse();
            listener.close();
        }
        softly.assertAll();
    }

    @SuppressWarnings("PMD.UnnecessaryModifier")
    @PolicyException(
            rule = "PMD.UnnecessaryModifier",
            reason = "Try-with-resources variables stay explicitly final under the required local-final policy.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void aStuckListenerAndAnUnreleasedResultAreCountedAsRemainingUntilTheyResolve()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AtomicLong reads = new AtomicLong();
        final LongSupplier clock = () -> reads.getAndIncrement() * SECOND;
        final CommonSettings.Common common =
                common(Duration.ZERO, Duration.ofMillis(1500), clock, new OwnerBudgets(fixture.resourceLimits));
        final UnreleasedHandlers unreleased = new UnreleasedHandlers();
        final UnreleasedHandler handler =
                new UnreleasedHandler(PreparedHandler.of(request -> {}), unreleased, () -> {});
        unreleased.add(handler);
        final OwnerShutdown shutdown = common.newOwnerShutdown(unreleased);
        final CountDownLatch inAccept = new CountDownLatch(1);
        try (final ServerSocketChannel server = ServerSocketChannel.open()) {
            server.bind(AppFixtureSupport.anyLoopback());
            final Listener listener = listener(server, inAccept);
            softly.assertThat(shutdown.register(listener)).isTrue();
            try (SocketChannel client = SocketChannel.open(server.getLocalAddress())) {
                if (!client.isConnected()) {
                    throw new AssertionError("client did not connect");
                }
                if (!inAccept.await(15, TimeUnit.SECONDS)) {
                    throw new AssertionError("listener did not accept the connection");
                }

                softly.assertThatThrownBy(
                                () -> shutdown.shutdown().toCompletableFuture().get(15, TimeUnit.SECONDS))
                        .hasCauseInstanceOf(ShutdownDeadlineExceededException.class);

                softly.assertThat(shutdown.result().resultNow().kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
                softly.assertThat(shutdown.result().resultNow().remainingResources())
                        .containsEntry(Resource.LISTENERS, 1L)
                        .containsEntry(Resource.UNRELEASED_HANDLERS, 1L);
                softly.assertThat(shutdown.terminated().toCompletableFuture().isDone())
                        .isFalse();

                release.countDown();
                final boolean claimed = handler.claim().isPresent();
                softly.assertThat(claimed).isTrue();
                if (claimed) {
                    shutdown.terminated().toCompletableFuture().get(15, TimeUnit.SECONDS);
                }
            }
        }
        softly.assertAll();
    }

    @Test
    void anEmptyUnreleasedRegistryDoesNotHoldBackTermination()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final OwnerShutdown shutdown = common(
                        Duration.ofSeconds(1), Duration.ofSeconds(2), () -> 0, new OwnerBudgets(fixture.resourceLimits))
                .newOwnerShutdown(new UnreleasedHandlers());

        shutdown.shutdown().toCompletableFuture().get(15, TimeUnit.SECONDS);

        shutdown.terminated().toCompletableFuture().get(15, TimeUnit.SECONDS);
        assertThat(shutdown.result().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
    }

    @SuppressWarnings("PMD.UnnecessaryModifier")
    @PolicyException(
            rule = "PMD.UnnecessaryModifier",
            reason = "Try-with-resources variables stay explicitly final under the required local-final policy.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void withoutAnUnreleasedRegistryTheRemainingCountOmitsIt()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AtomicLong reads = new AtomicLong();
        final LongSupplier clock = () -> reads.getAndIncrement() * SECOND;
        final OwnerShutdown shutdown = common(
                        Duration.ZERO, Duration.ofMillis(1500), clock, new OwnerBudgets(fixture.resourceLimits))
                .newOwnerShutdown(null);
        final CountDownLatch inAccept = new CountDownLatch(1);
        try (final ServerSocketChannel server = ServerSocketChannel.open()) {
            server.bind(AppFixtureSupport.anyLoopback());
            softly.assertThat(shutdown.register(listener(server, inAccept))).isTrue();
            try (SocketChannel client = SocketChannel.open(server.getLocalAddress())) {
                if (!client.isConnected()) {
                    throw new AssertionError("client did not connect");
                }
                if (!inAccept.await(15, TimeUnit.SECONDS)) {
                    throw new AssertionError("listener did not accept the connection");
                }

                softly.assertThatThrownBy(
                                () -> shutdown.shutdown().toCompletableFuture().get(15, TimeUnit.SECONDS))
                        .hasCauseInstanceOf(ShutdownDeadlineExceededException.class);

                softly.assertThat(shutdown.result().resultNow().remainingResources())
                        .containsOnlyKeys(Resource.LISTENERS);
                release.countDown();
                shutdown.terminated().toCompletableFuture().get(15, TimeUnit.SECONDS);
            }
        }
        softly.assertAll();
    }

    @Test
    void anUnreleasedResultAloneHoldsBackTerminationUntilItIsClaimed()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AtomicLong reads = new AtomicLong();
        final LongSupplier clock = () -> reads.getAndIncrement() * SECOND;
        final UnreleasedHandlers unreleased = new UnreleasedHandlers();
        final UnreleasedHandler handler =
                new UnreleasedHandler(PreparedHandler.of(request -> {}), unreleased, () -> {});
        unreleased.add(handler);
        final OwnerShutdown shutdown = common(
                        Duration.ZERO, Duration.ofMillis(1500), clock, new OwnerBudgets(fixture.resourceLimits))
                .newOwnerShutdown(unreleased);

        softly.assertThatThrownBy(
                        () -> shutdown.shutdown().toCompletableFuture().get(15, TimeUnit.SECONDS))
                .hasCauseInstanceOf(ShutdownDeadlineExceededException.class);

        softly.assertThat(shutdown.terminated().toCompletableFuture().isDone()).isFalse();
        final boolean claimed = handler.claim().isPresent();
        softly.assertThat(claimed).isTrue();
        if (claimed) {
            shutdown.terminated().toCompletableFuture().get(15, TimeUnit.SECONDS);
        }
        softly.assertAll();
    }
}
