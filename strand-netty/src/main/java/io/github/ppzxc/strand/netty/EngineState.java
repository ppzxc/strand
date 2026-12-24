package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.PreparationState;
import io.github.ppzxc.strand.netty.internal.ProgressSlots;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.channel.EventLoop;
import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EngineState {
    static final int MAX_STEP_UNITS = 64;
    static final int READ_CHUNK_BYTES = 16 * 1024;
    static final long WRITE_RETRY_NANOS = 1_000_000L;
    static final long NOTICE_SLOTS = 1;
    static final long NANOS_PER_MILLI = 1_000_000L;

    final ConnectionParams connectionParams;
    final AtomicReference<StrandChannel> channel;
    final EventLoop loop;
    final CollectionSpace collectionSpace;
    final ConnectionCommands commands;
    final OutgoingRequests outgoing;
    final EarlyRequests early;
    final IncomingRequests incoming;
    final ConnectionPreparation preparing;
    final ConnectionTeardown teardown;
    final LoopEvents events;
    final AtomicBoolean abortRequested = new AtomicBoolean();
    final AtomicBoolean stopped = new AtomicBoolean();

    @Nullable
    ConnectionLoop active;

    PreparationStage stage;
    final PreparationState preparation = new PreparationState();

    long resolvedBytes;
    final Queue<InetSocketAddress> pendingTargets = new ArrayDeque<>();

    final RequestBudgets requestBudgets;

    EngineState(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super();
        this.connectionParams = params;
        this.channel = new AtomicReference<>(channel);
        this.loop = params.eventLoop();
        this.requestBudgets = new RequestBudgets(params);
        this.commands = new ConnectionCommands(this, loop);
        this.outgoing = new OutgoingRequests(this, params, requestBudgets, commands);
        this.early = new EarlyRequests(params, preparation);
        this.incoming = new IncomingRequests(this, facade, params, requestBudgets, commands, early);
        this.preparing =
                new ConnectionPreparation(this, facade, params, params.factory, preparation, incoming, early, commands);
        final PeerAuthentication authentication = new PeerAuthentication(this, facade, params, commands, preparing);
        this.events = new LoopEvents(facade, params, outgoing, incoming, authentication, preparing);
        this.stage =
                params.role() == ConnectionParams.Role.CLIENT ? PreparationStage.CONNECTION : PreparationStage.SECURITY;
        this.collectionSpace = CollectionSpace.of(
                ProgressSlots.eventSlots(
                        params.budgets().usage(Resource.RESULT_EVENT_BYTES).limit(), params.maxFrameSize),
                ProgressSlots.outputSlots(
                        params.budgets().usage(Resource.CONTROL_OUTPUT_BYTES).limit()));
        this.teardown =
                new ConnectionTeardown(this, params, commands, outgoing, incoming, early, requestBudgets, preparing);
    }

    ConnectionParams params() {
        return connectionParams;
    }

    boolean isStopped() {
        return stopped.get();
    }

    void requestAbort() {
        abortRequested.set(true);
    }

    @Nullable
    ConnectionLoop activeLoop() {
        return active;
    }

    PreparationStage getStage() {
        return stage;
    }

    @Nullable
    StrandChannel getChannel() {
        return channel.get();
    }

    CollectionSpace getCollectionSpace() {
        return collectionSpace;
    }

    boolean isAbortRequested() {
        return abortRequested.get();
    }

    boolean isPreparing() {
        return preparation.isPreparing();
    }

    boolean isAtStage(final PreparationStage expected) {
        return stage == expected;
    }

    void setStage(final PreparationStage value) {
        stage = value;
    }

    void markStopped() {
        stopped.set(true);
    }

    StrandChannel currentChannel() {
        return Objects.requireNonNull(channel.get());
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void runOnLoop(final Runnable task) {
        try {
            loop.execute(task);
        } catch (RuntimeException e) {
            task.run();
        }
    }
}
