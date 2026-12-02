package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import io.github.ppzxc.strand.nio.internal.SerialExecutor;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally exercises NIO implementation types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class EngineRig implements AutoCloseable {
    static final int TYPE = AppFixture.TYPE;
    private static final long HOUR_MS = TimeUnit.HOURS.toMillis(1);

    private final AppFixture fixture;
    private final AtomicLong clock = new AtomicLong(TimeUnit.SECONDS.toNanos(1_000));
    private final InMemoryPassage clientPassage;
    private final EngineRigGatedPassage gate;
    private final EngineRigControls controlAccess;
    private final OwnerBudgets owner;
    private final ConnectionBudgets budgets;
    private final CompletableFuture<NioStrandConnection> ready = new CompletableFuture<>();
    private final NioStrandConnection connection;

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason = "The connection takes ownership of clientEnd and EngineRig.close aborts that connection.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    EngineRig(
            final ConnectionParams.Role role,
            final @Nullable RequestHandler handler,
            final InMemoryPassage.PassagePair pair,
            final @Nullable Executor appExecutor,
            final EngineRigTuning tuning) {
        this.fixture = new AppFixture.Builder()
                .connection(settings -> settings.limit(tuning.connLimit))
                .plain();
        final InMemoryPassage clientEnd = pair.first();
        final InMemoryPassage peerEnd = pair.second();
        clientEnd.manualTime();
        this.clientPassage = clientEnd;
        this.gate = new EngineRigGatedPassage(tuning.wrapPassage(clientEnd));
        final EndpointConfig config = tuning.transformConfig(EndpointConfig.defaults()
                .knownTypes(Collections.singleton(TYPE))
                .maxConcurrentStreams(8)
                .ackTimeoutMs(HOUR_MS)
                .idleIntervalMs(HOUR_MS * 24));
        final Endpoint peer = role == ConnectionParams.Role.CLIENT
                ? Endpoint.server(tuning.transformPeerConfig(config))
                : Endpoint.client(tuning.transformPeerConfig(config));
        final OwnerBudgets ownerBudgets = new OwnerBudgets(fixture.resourceLimits);
        this.owner = ownerBudgets;
        this.budgets = ownerBudgets.newConnection(fixture.resourceLimits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
        if (ConnectionAdmission.admit(budgets, space) != null) {
            throw new AssertionError("예약하지 못했다");
        }
        final Executor executor = appExecutor == null ? fixture.execution().application() : appExecutor;
        final ConnectionParams params = new ConnectionParams(
                role,
                config,
                remaining -> gate,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 1),
                new ConnectionRuntime(new SerialExecutor(executor), executor, budgets, space),
                new ConnectionTiming(
                        EndpointConfig.DEFAULT_FRAME_SIZE,
                        clock.get() + TimeUnit.HOURS.toNanos(1),
                        tuning.closeFinishNanos,
                        tuning.writeQueueLimit,
                        clock::get),
                new ConnectionParams.PreparationObserver() {
                    @Override
                    public void ready(final NioStrandConnection value) {
                        ready.complete(value);
                    }

                    @Override
                    public void failed(final PreparationFailure failure) {
                        ready.completeExceptionally(failure.cause());
                    }
                },
                new ConnectionHandlers(
                        handler,
                        null,
                        role == ConnectionParams.Role.SERVER
                                ? credentials -> AuthenticationResult.accepted("peer")
                                : null));
        this.connection = new NioStrandConnection(params);
        this.controlAccess =
                new EngineRigControls(fixture, clientPassage, gate, owner, peer, connection, ready, peerEnd, clock);
    }

    EngineRigControls controls() {
        return controlAccess;
    }

    @Override
    public void close() {
        gate.openGate();
        connection.abort();
        fixture.close();
    }
}
