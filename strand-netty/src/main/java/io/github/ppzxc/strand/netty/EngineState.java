package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.PreparationState;
import io.github.ppzxc.strand.netty.internal.ProgressSlots;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.channel.EventLoop;
import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Connection state retains the netty.internal channel, progress slots, and event queue.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class EngineState {
    static final int MAX_STEP_UNITS = 64;
    static final int READ_CHUNK_BYTES = 16 * 1024;
    static final long WRITE_RETRY_NANOS = 1_000_000L;
    static final long NOTICE_SLOTS = 1;
    static final long NANOS_PER_MILLI = 1_000_000L;
    static final long NO_DEADLINE = Long.MIN_VALUE;
    static final long REQUEST_OVERHEAD = 64;

    final NettyStrandConnection facade;
    final ConnectionParams connectionParams;
    final AtomicReference<StrandChannel> channel;
    final EventLoop loop;
    final CollectionSpace collectionSpace;
    final Queue<EngineRequest.Command> commands = new ConcurrentLinkedQueue<>();
    final ResultCompletion<CloseNotice> closeCompletion;
    final AtomicBoolean closeSubmitted = new AtomicBoolean();
    final AtomicBoolean wakeQueued = new AtomicBoolean();
    final AtomicBoolean tornDown = new AtomicBoolean();
    final AtomicBoolean abortRequested = new AtomicBoolean();
    final AtomicBoolean stopped = new AtomicBoolean();
    final AtomicReference<@Nullable RequestHandler> activeHandler = new AtomicReference<>();
    final AtomicBoolean handlerPrepared = new AtomicBoolean();
    ConnectionEngine.@Nullable EngineLoop active;
    PreparationStage stage;
    final PreparationState preparation = new PreparationState();
    final Queue<Event> earlyRequests = new ArrayDeque<>();

    @Nullable
    Endpoint loopEndpoint;

    boolean releasedNotified;
    long resolvedBytes;
    final Queue<InetSocketAddress> pendingTargets = new ArrayDeque<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Connection commands mutate this map only from the connection's serialized Netty event loop.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final Map<Long, EngineRequest.OutgoingEntry> pending = new HashMap<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Connection commands mutate this map only from the connection's serialized Netty event loop.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final Map<Long, IncomingRequest> incoming = new HashMap<>();

    CloseNotice finalNotice = CloseNotice.disconnected(null);

    @Nullable
    Throwable connectFailure;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Connection commands mutate this map only from the connection's serialized Netty event loop.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final Map<Long, EngineHold.HeldBytes> heldBytes = new HashMap<>();

    EngineState(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super();
        this.facade = facade;
        this.connectionParams = params;
        this.channel = new AtomicReference<>(channel);
        this.loop = params.eventLoop();
        this.stage =
                params.role() == ConnectionParams.Role.CLIENT ? PreparationStage.CONNECTION : PreparationStage.SECURITY;
        this.collectionSpace = CollectionSpace.of(
                ProgressSlots.eventSlots(
                        params.budgets().usage(Resource.RESULT_EVENT_BYTES).limit(), params.maxFrameSize),
                ProgressSlots.outputSlots(
                        params.budgets().usage(Resource.CONTROL_OUTPUT_BYTES).limit()));
        this.closeCompletion = new ResultCompletion<>(
                params.executor,
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget(),
                new ObservationBudget(NOTICE_SLOTS));
    }
}
