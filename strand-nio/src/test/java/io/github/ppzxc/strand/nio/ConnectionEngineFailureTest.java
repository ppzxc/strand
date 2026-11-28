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
import java.net.InetSocketAddress;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ConnectionEngineFailureTest {

    private AppFixture fixture;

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
        public void wakeup() {}

        @Override
        public void close() {}
    }

    private static final class Observed implements ConnectionParams.PreparationObserver {
        final CompletableFuture<PreparationFailure> failure = new CompletableFuture<>();

        @Override
        public void ready(NioStrandConnection connection) {}

        @Override
        public void failed(final PreparationFailure value) {
            failure.complete(value);
        }
    }

    private NioStrandConnection connectionWith(
            final ConnectionParams.PassageOpener opener, final Observed observed, final OwnerBudgets[] ownerOut) {
        fixture = AppFixture.plain();
        final ResourceLimits limits = fixture.limits;
        final OwnerBudgets owner = new OwnerBudgets(limits);
        ownerOut[0] = owner;
        final ConnectionBudgets budgets = owner.newConnection(limits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_MAX_FRAME_SIZE, null);
        assertThat(ConnectionEngine.admit(budgets, space)).isNull();
        final ConnectionParams params = new ConnectionParams(
                ConnectionParams.Role.CLIENT,
                EndpointConfig.defaults().maxConcurrentStreams(8),
                opener,
                new InetSocketAddress("127.0.0.1", 1),
                new SerialExecutor(fixture.executor),
                fixture.executor,
                budgets,
                space,
                EndpointConfig.DEFAULT_MAX_FRAME_SIZE,
                System.nanoTime() + TimeUnit.SECONDS.toNanos(10),
                TimeUnit.SECONDS.toNanos(5),
                64L << 20,
                System::nanoTime,
                observed,
                null,
                null,
                null);
        final NioStrandConnection connection = new NioStrandConnection(params);
        connection.start();
        return connection;
    }

    @Test
    void anUnexpectedErrorFromThePassageEndsTheConnectionAndKeepsTheCauseAsTheClosedResult() throws Exception {
        final Observed observed = new Observed();
        final OwnerBudgets[] owner = new OwnerBudgets[1];

        final NioStrandConnection connection = connectionWith(remaining -> new BrokenWritePassage(), observed, owner);

        final PreparationFailure failure = observed.failure.get(15, TimeUnit.SECONDS);
        final CloseNotice notice = fixture.result(connection.closed());
        assertThat(failure.cause()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(notice.cause()).containsSame(failure.cause());
        assertThat(owner[0].usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        assertThat(owner[0].usage(Resource.PREPARING_CONNECTIONS).current()).isZero();
    }

    @Test
    void anUnexpectedErrorWhileOpeningThePassageIsAPreparationFailureAtTheCurrentStage() throws Exception {
        final Observed observed = new Observed();
        final OwnerBudgets[] owner = new OwnerBudgets[1];
        final IllegalStateException boom = new IllegalStateException("opener bug");

        final NioStrandConnection connection = connectionWith(
                remaining -> {
                    throw boom;
                },
                observed,
                owner);

        final PreparationFailure failure = observed.failure.get(15, TimeUnit.SECONDS);
        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isSameAs(boom);
        assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
    }

    @Test
    void anIoErrorWhileOpeningThePassageIsAPreparationFailureToo() throws Exception {
        final Observed observed = new Observed();
        final OwnerBudgets[] owner = new OwnerBudgets[1];

        final NioStrandConnection connection = connectionWith(
                remaining -> {
                    throw new IOException("no route");
                },
                observed,
                owner);

        assertThat(observed.failure.get(15, TimeUnit.SECONDS).cause()).isInstanceOf(IOException.class);
        assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(owner[0].usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
    }
}
