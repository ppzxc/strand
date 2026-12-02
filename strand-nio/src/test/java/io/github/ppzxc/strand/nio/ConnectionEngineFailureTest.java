package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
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
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@SuppressWarnings({"PMD.LoosePackageCoupling"})
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally exercises NIO implementation types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class ConnectionEngineFailureTest {
    private @Nullable AppFixture fixture;

    @AfterEach
    void tearDown() {
        if (fixture != null) {
            fixture.close();
        }
    }

    private static final class BrokenWritePassage implements Passage {
        @Override
        public Inbound await(long timeoutMs, boolean waitForRead, boolean waitForWrite) {
            return Inbound.none();
        }

        @Override
        public int writeBytes(byte[] bytes, int offset, int length) {
            throw new UnsupportedOperationException();
        }

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason =
                        "This test passage intentionally ignores wakeup; comments on package-private test code are forbidden.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void wakeup() {}

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason =
                        "This test passage intentionally ignores close; comments on package-private test code are forbidden.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void close() {}
    }

    private static final class Observed implements ConnectionParams.PreparationObserver {
        final CompletableFuture<PreparationFailure> failure = new CompletableFuture<>();

        PreparationFailure awaitFailure() throws InterruptedException, ExecutionException, TimeoutException {
            return failure.get(15, TimeUnit.SECONDS);
        }

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason =
                        "This test observer intentionally ignores ready; comments on package-private test code are forbidden.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void ready(NioStrandConnection connection) {}

        @Override
        public void failed(final PreparationFailure value) {
            failure.complete(value);
        }
    }

    @SuppressWarnings("PMD.UseVarargs")
    @PolicyException(
            rule = "PMD.UseVarargs",
            reason = "This one-element array is an output holder, not a collection of optional arguments.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private NioStrandConnection connectionWith(
            final ConnectionParams.PassageOpener opener, final Observed observed, final OwnerBudgets[] ownerOut) {
        fixture = AppFixtureFactory.plain();
        final ResourceLimits limits = fixture.resourceLimits;
        final OwnerBudgets owner = new OwnerBudgets(limits);
        ownerOut[0] = owner;
        final ConnectionBudgets budgets = owner.newConnection(limits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
        assertThat(ConnectionAdmission.admit(budgets, space)).isNull();
        final ConnectionParams params = new ConnectionParams(
                ConnectionParams.Role.CLIENT,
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
                new ConnectionHandlers(null, null, null));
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

        final NioStrandConnection connection = connectionWith(remaining -> new BrokenWritePassage(), observed, owner);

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

        final NioStrandConnection connection = connectionWith(
                remaining -> {
                    throw boom;
                },
                observed,
                owner);

        final PreparationFailure failure = observed.awaitFailure();
        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isSameAs(boom);
        softly.assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertAll();
    }

    @Test
    void anIoErrorWhileOpeningThePassageIsAPreparationFailureToo()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Observed observed = new Observed();
        final OwnerBudgets[] owner = new OwnerBudgets[1];

        final NioStrandConnection connection = connectionWith(
                remaining -> {
                    throw new IOException("no route");
                },
                observed,
                owner);

        final PreparationFailure failure = observed.awaitFailure();
        softly.assertThat(failure.cause()).isInstanceOf(IOException.class);
        softly.assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(owner[0].usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        softly.assertAll();
    }
}
