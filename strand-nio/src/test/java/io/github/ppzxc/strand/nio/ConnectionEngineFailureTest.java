package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.Inbound;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import io.github.ppzxc.strand.nio.internal.Passage;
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

@SuppressWarnings("NullAway.Init")
class ConnectionEngineFailureTest {
    private AppFixture fixture;

    @AfterEach
    @SuppressWarnings("RedundantNullCheck")
    void tearDown() {
        if (fixture != null) {
            fixture.close();
        }
    }

    private static final class BrokenWritePassage implements Passage {
        private final Runnable broken;

        BrokenWritePassage(final Runnable broken) {
            this.broken = broken;
        }

        @Override
        public Inbound await(long timeoutMs, boolean waitForRead, boolean waitForWrite) {
            return Inbound.none();
        }

        @Override
        public int writeBytes(byte[] bytes, int offset, int length) {
            broken.run();
            return 0;
        }

        @Override
        public void wakeup() {}

        @Override
        public void close() {}
    }

    private static final class Observed implements ConnectionParams.PreparationObserver {
        final CompletableFuture<PreparationFailure> failure = new CompletableFuture<>();

        PreparationFailure awaitFailure() throws InterruptedException, ExecutionException, TimeoutException {
            return failure.get(15, TimeUnit.SECONDS);
        }

        @Override
        public void ready(NioStrandConnection connection) {}

        @Override
        public void failed(final PreparationFailure value) {
            failure.complete(value);
        }
    }

    @SuppressWarnings("PMD.UseVarargs")
    private NioStrandConnection connectionWith(
            final ConnectionParams.PassageOpener opener, final Observed observed, final OwnerBudgets[] ownerOut) {
        return startedConnection(ConnectionParams.Role.CLIENT, opener, observed, ownerOut);
    }

    @SuppressWarnings("PMD.UseVarargs")
    private NioStrandConnection startedConnection(
            final ConnectionParams.Role role,
            final ConnectionParams.PassageOpener opener,
            final Observed observed,
            final OwnerBudgets[] ownerOut) {
        fixture = AppFixtureFactory.plain();
        final ResourceLimits limits = fixture.resourceLimits;
        final OwnerBudgets owner = new OwnerBudgets(limits);
        ownerOut[0] = owner;
        final ConnectionBudgets budgets = owner.newConnection(limits);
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
                        System.nanoTime() + TimeUnit.SECONDS.toNanos(10),
                        TimeUnit.SECONDS.toNanos(5),
                        64L << 20,
                        System::nanoTime),
                observed,
                new ConnectionHandlers(null, null, null, null));
        final NioStrandConnection connection = new NioStrandConnection(params);
        connection.start();
        return connection;
    }

    @Test
    void anUnexpectedErrorFromThePassageEndsTheConnectionAndKeepsTheCauseAsTheClosedResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Observed observed = new Observed();
        final OwnerBudgets[] owner = new OwnerBudgets[1];

        final NioStrandConnection connection = connectionWith(
                remaining ->
                        new BrokenWritePassage(() -> FailingCallbacks.failWith(new UnsupportedOperationException())),
                observed,
                owner);

        final PreparationFailure failure = observed.awaitFailure();
        final CloseNotice notice = fixture.result(connection.closed());
        softly.assertThat(failure.cause()).isInstanceOf(UnsupportedOperationException.class);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).containsSame(failure.cause());
        softly.assertThat(owner[0].usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        softly.assertThat(owner[0].usage(Resource.PREPARING_CONNECTIONS).current())
                .isZero();
        softly.assertAll();
    }

    @Test
    void anUnexpectedErrorWhileOpeningThePassageIsAPreparationFailureAtTheCurrentStage()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Observed observed = new Observed();
        final OwnerBudgets[] owner = new OwnerBudgets[1];
        final IllegalStateException boom = new IllegalStateException("opener bug");

        final NioStrandConnection connection =
                connectionWith(remaining -> FailingCallbacks.failWith(boom), observed, owner);

        final PreparationFailure failure = observed.awaitFailure();
        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isSameAs(boom);
        softly.assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertAll();
    }

    @Test
    void aJvmErrorWhileOpeningThePassageIsReportedAsTheCause()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Observed observed = new Observed();
        final OwnerBudgets[] owner = new OwnerBudgets[1];
        final Error exhausted = new OutOfMemoryError("unable to create native thread");

        final NioStrandConnection connection =
                connectionWith(remaining -> FailingCallbacks.failWith(exhausted), observed, owner);

        final PreparationFailure failure = observed.awaitFailure();
        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isSameAs(exhausted);
        assertThat(fixture.result(connection.closed()).cause()).containsSame(exhausted);
        assertThat(owner[0].usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
    }

    @Test
    void aJvmErrorFromTheOpenPassageIsReportedAsTheCause()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Observed observed = new Observed();
        final OwnerBudgets[] owner = new OwnerBudgets[1];
        final Error exhausted = new OutOfMemoryError("Java heap space");

        final NioStrandConnection connection = connectionWith(
                remaining -> new BrokenWritePassage(() -> FailingCallbacks.failWith(exhausted)), observed, owner);

        assertThat(observed.awaitFailure().cause()).isSameAs(exhausted);
        assertThat(fixture.result(connection.closed()).cause()).containsSame(exhausted);
        assertThat(owner[0].usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
    }

    @Test
    void aServerThatCannotOpenThePassageFailsAtTheConnectionStage()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Observed observed = new Observed();
        final IOException exhausted = new IOException("Too many open files");

        startedConnection(
                ConnectionParams.Role.SERVER,
                remaining -> FailingCallbacks.failWith(exhausted),
                observed,
                new OwnerBudgets[1]);

        final PreparationFailure failure = observed.awaitFailure();
        assertThat(failure.cause()).isSameAs(exhausted);
        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
    }

    @Test
    void anIoErrorWhileOpeningThePassageIsAPreparationFailureToo()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Observed observed = new Observed();
        final OwnerBudgets[] owner = new OwnerBudgets[1];

        final NioStrandConnection connection =
                connectionWith(remaining -> FailingCallbacks.failWith(new IOException("no route")), observed, owner);

        final PreparationFailure failure = observed.awaitFailure();
        softly.assertThat(failure.cause()).isInstanceOf(IOException.class);
        softly.assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(owner[0].usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        softly.assertAll();
    }
}
