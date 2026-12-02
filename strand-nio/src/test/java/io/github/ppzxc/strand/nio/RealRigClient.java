package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import io.github.ppzxc.strand.nio.internal.SerialExecutor;
import io.github.ppzxc.strand.nio.internal.TlsSizes;
import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.channels.SocketChannel;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally exercises NIO implementation types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class RealRigClient {
    private final NioStrandConnection activeConnection;
    private final RecordingPassage recordedPassage;

    private static final class PreparationObserver implements ConnectionParams.PreparationObserver {
        private final CompletableFuture<NioStrandConnection> readySignal;

        private PreparationObserver(final CompletableFuture<NioStrandConnection> ready) {
            this.readySignal = ready;
        }

        @Override
        public void ready(final NioStrandConnection connection) {
            readySignal.complete(connection);
        }

        @Override
        public void failed(final PreparationFailure failure) {
            readySignal.completeExceptionally(failure.cause());
        }
    }

    RealRigClient(final AppFixture fixture, final PausableRelay relay, final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final InetSocketAddress relayAddress = new InetSocketAddress(InetAddress.getLoopbackAddress(), relay.port());
        final OwnerBudgets owner = new OwnerBudgets(fixture.resourceLimits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final ProgressSpace space = ProgressSpace.derive(
                8, 8, fixture.maxFrameSizeValue, tls ? TlsSizes.of(TlsTestSupport.client()) : null);
        if (ConnectionAdmission.admit(budgets, space) != null) {
            throw new AssertionError("예약하지 못했다");
        }
        final SSLContext clientContext = tls ? TlsTestSupport.client() : null;
        final RecordingPassage[] opened = new RecordingPassage[1];
        final CompletableFuture<NioStrandConnection> ready = new CompletableFuture<>();
        final ConnectionParams params = new ConnectionParams(
                ConnectionParams.Role.CLIENT,
                EndpointConfig.defaults()
                        .maxFrameSize(fixture.maxFrameSizeValue)
                        .maxConcurrentStreams(8),
                remaining -> {
                    final SocketChannel channel = SocketChannel.open();
                    channel.setOption(StandardSocketOptions.SO_SNDBUF, 4096);
                    channel.setOption(StandardSocketOptions.TCP_NODELAY, true);
                    channel.socket().connect(relayAddress);
                    opened[0] = new RecordingPassage(
                            PassageFactory.open(channel, clientContext, relayAddress.getHostString(), relay.port()));
                    return opened[0];
                },
                relayAddress,
                new ConnectionRuntime(
                        new SerialExecutor(fixture.execution().application()),
                        fixture.execution().application(),
                        budgets,
                        space),
                new ConnectionTiming(
                        fixture.maxFrameSizeValue,
                        System.nanoTime() + TimeUnit.SECONDS.toNanos(10),
                        TimeUnit.SECONDS.toNanos(5),
                        64L << 20,
                        System::nanoTime),
                new PreparationObserver(ready),
                new ConnectionHandlers(null, null, null));
        final NioStrandConnection created = new NioStrandConnection(params);
        created.start();
        this.activeConnection = ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        this.recordedPassage = opened[0];
    }

    NioStrandConnection connection() {
        return activeConnection;
    }

    RecordingPassage recording() {
        return recordedPassage;
    }
}
