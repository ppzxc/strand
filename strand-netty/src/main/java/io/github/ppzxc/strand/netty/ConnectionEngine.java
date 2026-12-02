package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.AuthDecision;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.PreparationState;
import io.github.ppzxc.strand.core.internal.ReceiveProgress;
import io.github.ppzxc.strand.core.internal.WriteQueueLimit;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.MessageWire;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.github.ppzxc.strand.netty.internal.TlsEngines;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import io.github.ppzxc.strand.netty.internal.WebSocketStatus;
import io.github.ppzxc.strand.netty.internal.WireFactory;
import io.github.ppzxc.strand.netty.internal.WireMessage;
import io.github.ppzxc.strand.netty.internal.WireUpgradeException;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.EventLoop;
import io.netty.channel.FixedRecvByteBufAllocator;
import io.netty.util.ReferenceCountUtil;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.net.ssl.SSLEngine;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class ConnectionEngine {
    static final int MAX_STEP_UNITS = 64;
    static final int READ_CHUNK_BYTES = 16 * 1024;
    private static final long WRITE_RETRY_NANOS = 1_000_000L;

    private static final long NOTICE_SLOTS = 1;

    private static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.netty");

    private static final long NANOS_PER_MILLI = 1_000_000L;
    private static final byte[] EMPTY = new byte[0];
    private static final long NO_DEADLINE = Long.MIN_VALUE;

    private final NettyStrandConnection facade;
    private final ConnectionParams connectionParams;
    private final AtomicReference<StrandChannel> channel;
    private final EventLoop loop;
    private final CollectionSpace collectionSpace;
    private final Queue<Command> commands = new ConcurrentLinkedQueue<>();
    private final ResultCompletion<CloseNotice> closeCompletion;
    private final AtomicBoolean closeSubmitted = new AtomicBoolean();
    private final AtomicBoolean wakeQueued = new AtomicBoolean();
    private final AtomicBoolean tornDown = new AtomicBoolean();
    private final AtomicBoolean abortRequested = new AtomicBoolean();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final AtomicReference<@Nullable RequestHandler> activeHandler = new AtomicReference<>();

    private final AtomicBoolean handlerPrepared = new AtomicBoolean();

    private @Nullable EngineLoop active;
    private PreparationStage stage;
    private final PreparationState preparation = new PreparationState();
    private static final long REQUEST_OVERHEAD = 64;

    private final Queue<Event> earlyRequests = new ArrayDeque<>();
    private @Nullable Endpoint loopEndpoint;

    private boolean releasedNotified;
    private long resolvedBytes;
    private final Queue<InetSocketAddress> pendingTargets = new ArrayDeque<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Connection commands mutate this map only from the connection's serialized Netty event loop.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, OutgoingEntry> pending = new HashMap<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Connection commands mutate this map only from the connection's serialized Netty event loop.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, IncomingRequest> incoming = new HashMap<>();

    private CloseNotice finalNotice = CloseNotice.disconnected(null);
    private @Nullable Throwable connectFailure;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Connection commands mutate this map only from the connection's serialized Netty event loop.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, HeldBytes> heldBytes = new HashMap<>();

    ConnectionEngine(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        this.facade = facade;
        this.connectionParams = params;
        this.channel = new AtomicReference<>(channel);
        this.loop = params.eventLoop();
        this.stage =
                params.role() == ConnectionParams.Role.CLIENT ? PreparationStage.CONNECTION : PreparationStage.SECURITY;
        this.collectionSpace = CollectionSpace.of(
                ProgressSpace.eventSlots(usageLimit(Resource.RESULT_EVENT_BYTES), params.maxFrameSize),
                ProgressSpace.outputSlots(usageLimit(Resource.CONTROL_OUTPUT_BYTES)));
        this.closeCompletion = new ResultCompletion<>(
                params.executor,
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget(),
                new ObservationBudget(NOTICE_SLOTS));
        installChannel(channel);
    }

    private void installChannel(final StrandChannel installed) {
        final int chunk = connectionParams.packetBufferSize(READ_CHUNK_BYTES);
        installed.config().setAllocator(connectionParams.allocator);
        installed.config().setRecvByteBufAllocator(new FixedRecvByteBufAllocator(chunk));
        installed.pipeline().addLast(new Handler());
        installed.closeFuture().addListener(future -> {
            if (installed.equals(Objects.requireNonNull(channel.get()))) {
                onChannelClosed();
            }
        });
    }

    private long usageLimit(final Resource resource) {
        return connectionParams.budgets().usage(resource).limit();
    }

    void startClient(final InetSocketAddress target) {
        connectionParams.bindAttempt(this);
        armPreparationTimer();
        if (!target.isUnresolved()) {
            runOnLoop(() -> connectTo(Collections.singletonList(target), 0));
            return;
        }
        if (!connectionParams.budgets().tryReserveOwner(Resource.RESOLVE_TASKS, 1)) {
            setupFailed(new IOException(new ResourceExhaustedException(Resource.RESOLVE_TASKS)));
            return;
        }
        try {
            connectionParams.executeApplication(() -> resolveThenConnect(target));
        } catch (RuntimeException | Error e) {
            connectionParams.budgets().releaseOwner(Resource.RESOLVE_TASKS, 1);
            setupFailed(e);
        }
    }

    private void resolveThenConnect(final InetSocketAddress target) {
        InetAddress[] addresses = null;
        Throwable failure = null;
        try {
            addresses = connectionParams.resolve(target.getHostString());
        } catch (Throwable t) {
            failure = t;
        } finally {
            connectionParams.budgets().releaseOwner(Resource.RESOLVE_TASKS, 1);
        }
        if (failure != null) {
            setupFailed(failure);
            return;
        }
        final List<InetSocketAddress> targets = new ArrayList<>();
        for (final InetAddress each : addresses == null ? new InetAddress[0] : addresses) {
            targets.add(new InetSocketAddress(each, target.getPort()));
        }
        if (targets.isEmpty()) {
            setupFailed(new UnknownHostException(target.getHostString()));
            return;
        }
        long bytes = 0;
        for (final InetSocketAddress each : targets) {
            bytes += each.getAddress().getAddress().length;
        }
        final long reserve = bytes;
        runOnLoop(() -> connectTo(targets, reserve));
    }

    private boolean attemptEnded() {
        return connectFailure != null || tornDown.get();
    }

    private void connectTo(final List<InetSocketAddress> targets, final long bytes) {
        if (attemptEnded()) {
            return;
        }
        if (connectionParams.hasPreparationBytes()) {
            if (!connectionParams.tryReservePreparationBytes(bytes)) {
                setupFailed(new ResourceExhaustedException(Resource.PREPARATION_BYTES));
                return;
            }
            resolvedBytes = bytes;
        }
        pendingTargets.addAll(targets);
        connectNext();
    }

    private void connectNext() {
        final InetSocketAddress target = pendingTargets.remove();
        final long remaining = connectionParams.prepareByNanos - connectionParams.nanoTime();
        if (remaining <= 0) {
            setupFailed(new PreparationDeadlineExceededException());
            return;
        }
        final StrandChannel current = Objects.requireNonNull(channel.get());
        current.config().setConnectTimeoutMillis((int) Math.min(remaining / NANOS_PER_MILLI + 1, Integer.MAX_VALUE));
        final ChannelFuture registration;
        try {
            registration = loop.register(current);
        } catch (RuntimeException e) {
            setupFailed(e);
            return;
        }
        registration.addListener((ChannelFutureListener) future -> {
            if (future.isSuccess()) {
                current.connect(target).addListener((ChannelFutureListener) connected -> {
                    if (!connected.isSuccess()) {
                        connectFailed(current, connected.cause());
                    }
                });
            } else {
                setupFailed(future.cause());
            }
        });
    }

    @SuppressWarnings("FutureReturnValueIgnored")
    @PolicyException(
            rule = "FutureReturnValueIgnored",
            reason = "The failed channel is closed for cleanup; the installed close listener owns terminal handling.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void connectFailed(final StrandChannel failed, final Throwable cause) {
        if (attemptEnded()) {
            return;
        }
        if (pendingTargets.isEmpty()) {
            setupFailed(cause);
            return;
        }
        final StrandChannel next = new StrandChannel();
        next.config().setTcpNoDelay(true);
        channel.set(next);
        installChannel(next);
        failed.close();
        connectNext();
    }

    void startServer() {
        armPreparationTimer();
        final ChannelFuture registration;
        try {
            registration = loop.register(Objects.requireNonNull(channel.get()));
        } catch (RuntimeException e) {
            setupFailed(e);
            return;
        }
        registration.addListener((ChannelFutureListener) future -> {
            if (!future.isSuccess()) {
                setupFailed(future.cause());
            }
        });
    }

    private void setupFailed(final Throwable cause) {
        final Runnable fail = () -> {
            if (connectFailure == null) {
                connectFailure = cause;
                finalNotice = CloseNotice.disconnected(cause);
            }
            closeChannel();
        };
        if (loop.inEventLoop()) {
            fail.run();
        } else {
            runOnLoop(fail);
        }
    }

    private void runOnLoop(final Runnable task) {
        try {
            loop.execute(task);
        } catch (RuntimeException e) {
            task.run();
        }
    }

    @SuppressWarnings({"FutureReturnValueIgnored", "EmptyCatch", "PMD.EmptyCatchBlock"})
    @PolicyException(
            rule = "FutureReturnValueIgnored",
            reason =
                    "The timer is scheduled only for its deadline callback; retaining its future would not change timer ownership.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "EmptyCatch",
            reason =
                    "The event loop can reject the deadline timer while shutting down; connection termination is handled by the close callback.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.EmptyCatchBlock",
            reason =
                    "A rejected deadline timer means the loop is stopping; the close callback terminates the connection.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void armPreparationTimer() {
        final long remaining = Math.max(0, connectionParams.prepareByNanos - connectionParams.nanoTime());
        try {
            loop.schedule(
                    () -> {
                        if (active == null && preparation.isPreparing()) {
                            final PreparationDeadlineExceededException deadline =
                                    new PreparationDeadlineExceededException();
                            setupFailed(deadline);
                        }
                    },
                    remaining / NANOS_PER_MILLI + 1,
                    TimeUnit.MILLISECONDS);
        } catch (RuntimeException e) {
        }
    }

    @SuppressWarnings("FutureReturnValueIgnored")
    @PolicyException(
            rule = "FutureReturnValueIgnored",
            reason =
                    "Channel closure is observed by the installed channel close callback, which completes transport cleanup.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void closeChannel() {
        final StrandChannel current = Objects.requireNonNull(channel.get());
        if (current.isRegistered()) {
            current.close();
        } else {
            current.unsafe().closeForcibly();
            onChannelClosed();
        }
    }

    private final class Handler extends ChannelInboundHandlerAdapter {

        @Override
        public void channelActive(ChannelHandlerContext ctx) {
            onActive();
        }

        @Override
        public void channelRead(ChannelHandlerContext ctx, final Object message) {
            try {
                if (message instanceof ByteBuf) {
                    onRead((ByteBuf) message);
                }
            } finally {
                ReferenceCountUtil.release(message);
            }
        }

        @Override
        public void exceptionCaught(final ChannelHandlerContext ctx, final Throwable cause) {
            if (ctx.channel().equals(channel.get())) {
                onException(cause);
            }
        }
    }

    private void onActive() {
        if (stopped.get() || active != null) {
            return;
        }
        pendingTargets.clear();
        releaseResolvedBytes();
        try {
            stage = connectionParams.hasTls()
                    ? PreparationStage.SECURITY
                    : connectionParams.isWebSocketTransport() ? PreparationStage.UPGRADE : PreparationStage.HELLO;
            final EngineLoop created = new EngineLoop();
            active = created;
            created.drive();
        } catch (IOException | RuntimeException e) {
            connectFailure = e;
            finalNotice = CloseNotice.disconnected(e);
            closeChannel();
        }
    }

    private void onRead(final ByteBuf buffer) {
        final EngineLoop current = active;
        if (current == null || stopped.get()) {
            return;
        }
        final byte[] bytes = new byte[buffer.readableBytes()];
        buffer.readBytes(bytes);
        current.accept(bytes);
    }

    private void onException(final Throwable cause) {
        final EngineLoop current = active;
        if (current == null) {
            setupFailed(cause);
            return;
        }
        current.transportFailed(cause);
        current.drive();
        closeChannel();
    }

    private void onChannelClosed() {
        if (!tornDown.compareAndSet(false, true)) {
            return;
        }
        Throwable fatal = null;
        try {
            final EngineLoop current = active;
            if (current != null) {
                current.channelClosed();
            }
        } catch (RuntimeException e) {
            fatal = e;
        } finally {
            stopped.set(true);
            try {
                abandonRemaining();
                failLeftovers();
                final Throwable cause = fatal != null ? fatal : connectFailure;
                failPreparation(stage, cause != null ? cause : new IllegalStateException("연결이 준비 중에 끝났다"));
            } finally {
                runOnLoop(this::complete);
            }
        }
    }

    @SuppressWarnings({"EmptyCatch", "PMD.EmptyCatchBlock"})
    @PolicyException(
            rule = "EmptyCatch",
            reason = "A rejected retry means the event loop is stopping; completion runs immediately after the catch.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.EmptyCatchBlock",
            reason = "A rejected retry means the event loop is stopping; completion runs immediately after the catch.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void complete() {
        if (Objects.requireNonNull(channel.get()).socketHeld() && !loop.isShuttingDown()) {
            try {
                loop.schedule(this::complete, WRITE_RETRY_NANOS, TimeUnit.NANOSECONDS)
                        .addListener(timer -> {
                            if (timer.isCancelled()) {
                                finishClosed();
                            }
                        });
                return;
            } catch (RejectedExecutionException e) {
            }
        }
        finishClosed();
    }

    private void finishClosed() {
        releaseSlots();
        completeReleased();
        closeCompletion.complete(finalNotice);
        connectionParams.terminate();
    }

    private void failLeftovers() {
        pending.values().forEach(entry -> entry.finish(Status.UNAVAILABLE, Certainty.UNKNOWN, EMPTY));
        pending.clear();
        new ArrayList<>(incoming.values())
                .forEach(request -> finishIncoming(request.state(), RequestEnd.connectionEnd()));
    }

    static @Nullable Resource admit(final ConnectionBudgets budgets, final ProgressSpace space) {
        if (!budgets.tryReserveOwner(Resource.PREPARING_CONNECTIONS, 1)) {
            return Resource.PREPARING_CONNECTIONS;
        }
        if (!budgets.tryReserveOwner(Resource.TOTAL_CONNECTIONS, 1)) {
            budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
            return Resource.TOTAL_CONNECTIONS;
        }
        final Resource failed = reserveProgress(budgets, space);
        if (failed != null) {
            budgets.releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
            budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
        }
        return failed;
    }

    private static Resource[] progressKinds() {
        return new Resource[] {
            Resource.FRAME_ASSEMBLY_BYTES,
            Resource.CONTROL_OUTPUT_BYTES,
            Resource.RESULT_EVENT_BYTES,
            Resource.TLS_PLAINTEXT_BYTES,
            Resource.TLS_CIPHERTEXT_BYTES,
            Resource.TLS_CONTROL_BYTES
        };
    }

    private static long[] progressAmounts(final ProgressSpace space) {
        return new long[] {
            space.frameAssembly(),
            space.controlOutput(),
            space.resultEvent(),
            space.tlsPlaintext(),
            space.tlsCiphertext(),
            space.tlsControl()
        };
    }

    private static @Nullable Resource reserveProgress(final ConnectionBudgets budgets, final ProgressSpace space) {
        final Resource[] kinds = progressKinds();
        final long[] amounts = progressAmounts(space);
        for (int i = 0; i < kinds.length; i++) {
            if (!budgets.tryReserve(kinds[i], amounts[i])) {
                releaseProgress(budgets, space, i);
                return kinds[i];
            }
        }
        return null;
    }

    static void cancelAdmission(final ConnectionBudgets budgets, final ProgressSpace space) {
        releaseProgress(budgets, space, progressKinds().length);
        budgets.releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
        budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
    }

    private static void releaseProgress(final ConnectionBudgets budgets, final ProgressSpace space, final int count) {
        final Resource[] kinds = progressKinds();
        final long[] amounts = progressAmounts(space);
        for (int i = 0; i < count; i++) {
            budgets.release(kinds[i], amounts[i]);
        }
    }

    private void releaseResolvedBytes() {
        if (resolvedBytes > 0) {
            connectionParams.releasePreparationBytes(resolvedBytes);
            resolvedBytes = 0;
        }
    }

    private static final class HeldBytes {
        final Resource resource;
        final long amount;

        HeldBytes(final Resource resource, final long amount) {
            this.resource = resource;
            this.amount = amount;
        }
    }

    private void holdBytes(final long streamId, final Resource resource, final long amount) {
        if (amount > 0) {
            heldBytes.put(streamId, new HeldBytes(resource, amount));
        }
    }

    private void returnHeldBytes(final long streamId) {
        final HeldBytes held = heldBytes.remove(streamId);
        if (held != null) {
            connectionParams.budgets().release(held.resource, held.amount);
        }
    }

    private void returnAllHeldBytes() {
        for (final HeldBytes held : heldBytes.values()) {
            connectionParams.budgets().release(held.resource, held.amount);
        }
        heldBytes.clear();
    }

    private void releaseSlots() {
        dropEarlyRequests(false);
        returnAllHeldBytes();
        connectionParams.releaseAllPreparationBytes();
        releaseProgress(connectionParams.budgets(), connectionParams.space, progressKinds().length);
        connectionParams.budgets().releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
        releasePreparingSlot();
    }

    private void releasePreparingSlot() {
        preparation.releaseSlot(() -> connectionParams.budgets().releaseOwner(Resource.PREPARING_CONNECTIONS, 1));
    }

    ResourceUsage usage(final Resource resource) {
        return connectionParams.budgets().usage(resource);
    }

    Result<CloseNotice> closed() {
        return closeCompletion;
    }

    void close() {
        if (closeSubmitted.compareAndSet(false, true)) {
            submit(new EndpointCall(endpoint -> endpoint.close(ErrorCode.NO_ERROR)));
        }
    }

    void expireCredential() {
        requireServer("expireCredential");
        submit(new EndpointCall(Endpoint::credentialExpired));
    }

    void revokeCredential() {
        requireServer("revokeCredential");
        submit(new EndpointCall(Endpoint::credentialRevoked));
    }

    void closeExcessiveUse() {
        submit(new EndpointCall(endpoint -> endpoint.close(ErrorCode.EXCESSIVE_USE)));
    }

    private void requireServer(final String operation) {
        if (connectionParams.role() != ConnectionParams.Role.SERVER) {
            throw new IllegalStateException(operation + "은 서버 연결에서만 부를 수 있다");
        }
    }

    void abort() {
        abortRequested.set(true);
        wake();
    }

    void shutdownClose() {
        connectionParams.cancelAttempt();
        close();
    }

    void shutdownAbort() {
        connectionParams.cancelAttempt();
        abort();
    }

    void cancelAttempt() {
        runOnLoop(() -> {
            if (!preparation.isPreparing()) {
                return;
            }
            if (active == null) {
                setupFailed(new ConnectionAttemptCancelledException());
            } else {
                submit(new CancelAttemptCommand());
            }
        });
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        final byte[] extensions = request.extensions().toWire();
        final long bytes = (long) request.payloadLength() + extensions.length;
        final long deadlineAt = options.deadline().isPresent()
                ? deadlineAfter(options.deadline().get())
                : NO_DEADLINE;
        final ResultCompletion<RequestResult> result = new ResultCompletion<>(
                connectionParams.executor,
                connectionParams.budgets().observationBudget(),
                connectionParams.budgets().ownerObservationBudget());
        if (stopped.get()) {
            final OutgoingEntry rejected = new OutgoingEntry(result, request.type(), EMPTY, EMPTY, bytes, deadlineAt);
            rejected.finishLocally(Status.UNAVAILABLE, Certainty.NOT_PROCESSED, null);
            return new Handle(rejected);
        }
        final Resource exhausted = reserveOutgoing(bytes);
        if (exhausted != null) {
            final OutgoingEntry rejected = new OutgoingEntry(result, request.type(), EMPTY, EMPTY, bytes, deadlineAt);
            rejected.finishLocally(0, null, exhausted);
            return new Handle(rejected);
        }
        final OutgoingEntry entry =
                new OutgoingEntry(result, request.type(), extensions, request.payload(), bytes, deadlineAt);
        entry.reserved = true;
        submit(new RequestCommand(entry));
        return new Handle(entry);
    }

    private long deadlineAfter(final Duration duration) {
        long nanos;
        try {
            nanos = duration.toNanos();
        } catch (ArithmeticException e) {
            nanos = Long.MAX_VALUE;
        }
        return Saturating.add(connectionParams.nanoTime(), nanos);
    }

    private @Nullable Resource reserveOutgoing(final long bytes) {
        if (!connectionParams.budgets().tryReserve(Resource.OUTGOING_REQUESTS, 1)) {
            return Resource.OUTGOING_REQUESTS;
        }
        if (!connectionParams.budgets().tryReserve(Resource.OUTGOING_BYTES, bytes)) {
            connectionParams.budgets().release(Resource.OUTGOING_REQUESTS, 1);
            return Resource.OUTGOING_BYTES;
        }
        return null;
    }

    private void releaseOutgoing(final long bytes) {
        connectionParams.budgets().release(Resource.OUTGOING_BYTES, bytes);
        connectionParams.budgets().release(Resource.OUTGOING_REQUESTS, 1);
    }

    Result<ResponseAcceptance> respond(final IncomingRequest request, final int status, final byte[] body) {
        final IncomingState state = request.state();
        final ResultCompletion<ResponseAcceptance> result = new ResultCompletion<>(
                connectionParams.executor,
                connectionParams.budgets().observationBudget(),
                connectionParams.budgets().ownerObservationBudget());
        final ResponseAcceptance ended = state.endedAcceptance();
        if (ended != null) {
            result.complete(ended);
            return result;
        }
        if (!state.tryStartResponding()) {
            result.complete(ResponseAcceptance.resourceExhausted(Resource.RESPONSE_BYTES));
            return result;
        }
        if (!connectionParams.budgets().tryReserve(Resource.RESPONSE_BYTES, body.length)) {
            state.stopResponding();
            final ResponseAcceptance nowEnded = state.endedAcceptance();
            result.complete(
                    nowEnded != null ? nowEnded : ResponseAcceptance.resourceExhausted(Resource.RESPONSE_BYTES));
            return result;
        }
        submit(new RespondCommand(state, status, body.clone(), result));
        return result;
    }

    private final class Handle implements RequestHandle {
        private final OutgoingEntry entry;
        private final AtomicBoolean cancelSubmitted = new AtomicBoolean();
        private final LoopBoundResult requestResult;

        Handle(final OutgoingEntry entry) {
            this.entry = entry;
            this.requestResult = new LoopBoundResult(entry.result, loop);
        }

        @Override
        public Result<RequestResult> result() {
            return requestResult;
        }

        @Override
        public void cancel() {
            if (!entry.isDone() && cancelSubmitted.compareAndSet(false, true)) {
                submit(new CancelCommand(entry));
            }
        }
    }

    private interface Command {
        void execute(EngineLoop loop);

        void abandon();
    }

    private static final class EndpointCall implements Command {
        private final Consumer<Endpoint> call;

        EndpointCall(final Consumer<Endpoint> call) {
            this.call = call;
        }

        @Override
        public void execute(final EngineLoop loop) {
            call.accept(loop.endpoint());
        }

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        public void abandon() {}
    }

    private final class RequestCommand implements Command {
        private final OutgoingEntry entry;

        RequestCommand(final OutgoingEntry entry) {
            this.entry = entry;
        }

        @Override
        public void execute(final EngineLoop loop) {
            loop.advanceClock();
            long remainingMs = 0;
            if (entry.deadlineAtNanos != NO_DEADLINE) {
                final long remaining = entry.deadlineAtNanos - connectionParams.nanoTime();
                if (remaining <= 0) {
                    entry.finish(Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED, EMPTY);
                    return;
                }
                remainingMs = remaining / NANOS_PER_MILLI + 1;
            }
            try {
                final long ticket = loop.endpoint().request(entry.type, entry.payload, remainingMs, entry.extensions);
                entry.releaseBody();
                entry.ticket = ticket;
                pending.put(ticket, entry);
            } catch (IllegalArgumentException e) {
                entry.finishLocally(0, null, Resource.PEER_FRAME_SIZE);
            }
        }

        @Override
        public void abandon() {
            entry.finishLocally(Status.UNAVAILABLE, Certainty.NOT_PROCESSED, null);
        }
    }

    private static final class CancelCommand implements Command {
        private final ConnectionEngine.OutgoingEntry entry;

        CancelCommand(final ConnectionEngine.OutgoingEntry entry) {
            this.entry = entry;
        }

        @Override
        public void execute(final EngineLoop loop) {
            loop.endpoint().cancelRequest(entry.ticket);
        }

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        public void abandon() {}
    }

    private final class RespondCommand implements Command {
        private final IncomingState state;
        private final int status;

        private final byte[] body;

        private final ResultCompletion<ResponseAcceptance> result;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "respond() clones caller bytes before placing them in this private queued command.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        RespondCommand(
                final IncomingState state,
                final int status,
                final byte[] body,
                final ResultCompletion<ResponseAcceptance> result) {
            this.state = state;
            this.status = status;
            this.body = body;
            this.result = result;
        }

        @Override
        public void execute(final EngineLoop loop) {
            ResponseAcceptance acceptance;
            boolean accepted = false;
            try {
                if (state.responded) {
                    acceptance = ResponseAcceptance.alreadyResponded();
                } else if (loop.endpoint().respond(state.streamId, status, body)) {
                    state.responded = true;
                    accepted = true;
                    acceptance = ResponseAcceptance.accepted();
                } else {
                    acceptance = ResponseAcceptance.requestEnded();
                    returnIncoming(state);
                }
            } catch (IllegalArgumentException e) {
                assert status >= 0 && status <= 16 : "검증을 지난 status여야 한다: " + status;
                acceptance = ResponseAcceptance.resourceExhausted(Resource.PEER_FRAME_SIZE);
            }
            if (accepted) {
                holdBytes(state.streamId, Resource.RESPONSE_BYTES, body.length);
            } else {
                connectionParams.budgets().release(Resource.RESPONSE_BYTES, body.length);
            }
            state.stopResponding();
            if (accepted) {
                finishIncoming(state, RequestEnd.responseAccepted());
            }
            result.complete(acceptance);
        }

        @Override
        public void abandon() {
            connectionParams.budgets().release(Resource.RESPONSE_BYTES, body.length);
            state.stopResponding();
            result.complete(ResponseAcceptance.requestEnded());
        }
    }

    private static final class CancelAttemptCommand implements Command {
        @Override
        public void execute(final EngineLoop loop) {
            loop.cancelAttempt();
        }

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        public void abandon() {}
    }

    private final class AuthenticationCompleteCommand implements Command {
        private final long authenticationId;
        private final AuthenticationResult result;
        private final @Nullable Throwable failure;

        AuthenticationCompleteCommand(
                final long authenticationId,
                final @Nullable AuthenticationResult result,
                final @Nullable Throwable failure) {
            this.authenticationId = authenticationId;
            this.result = result == null ? AuthenticationResult.unavailable() : result;
            this.failure = failure;
        }

        @Override
        public void execute(final EngineLoop loop) {
            if (failure != null) {
                loop.endpoint().completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
                failPreparation(PreparationStage.AUTHENTICATION, failure);
                return;
            }
            switch (result.kind()) {
                case ACCEPTED:
                    loop.endpoint().completeAuthentication(authenticationId, AuthDecision.PASS, result.lifetime());
                    facade.authenticated(new AuthenticatedPeer(
                            Objects.requireNonNull(result.principal()), connectionParams.peerAddress()));
                    startFactory(loop);
                    break;
                case REJECTED:
                    loop.endpoint().completeAuthentication(authenticationId, AuthDecision.REJECT);
                    failPreparation(PreparationStage.AUTHENTICATION, new AuthenticationRejectedException());
                    break;
                default:
                    loop.endpoint().completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
                    failPreparation(PreparationStage.AUTHENTICATION, new IllegalStateException("인증 서비스를 쓸 수 없다"));
                    break;
            }
        }

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        public void abandon() {}
    }

    private final class FactoryCompleteCommand implements Command {
        private final @Nullable PreparedHandler prepared;
        private final @Nullable Throwable failure;

        FactoryCompleteCommand(final @Nullable PreparedHandler prepared, final @Nullable Throwable failure) {
            this.prepared = prepared;
            this.failure = failure;
        }

        @Override
        public void execute(final EngineLoop loop) {
            final PreparedHandler handler = prepared;
            if (handler == null) {
                connectionParams.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                final Throwable cause = failure == null ? new IllegalStateException("팩터리가 핸들러를 돌려주지 않았다") : failure;
                failPreparation(PreparationStage.HANDLER_FACTORY, cause);
                loop.endpoint().close(ErrorCode.INTERNAL_ERROR);
                return;
            }
            if (!preparation.isPreparing() || loop.closedSeen) {
                dispose(handler);
                return;
            }
            if (preparation.finish()) {
                connectionParams.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                publishReady(loop, handler.handler());
            } else {
                dispose(handler);
            }
        }

        @Override
        public void abandon() {
            final PreparedHandler handler = prepared;
            if (handler == null) {
                connectionParams.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
            } else {
                dispose(handler);
            }
        }
    }

    private void dispose(final PreparedHandler handler) {
        try {
            connectionParams.executeApplication(() -> {
                try {
                    handler.dispose();
                } finally {
                    connectionParams.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                }
            });
        } catch (RuntimeException | Error e) {
            final UnreleasedHandlers registry = Objects.requireNonNull(connectionParams.unreleased);
            registry.add(new UnreleasedHandler(
                    handler, registry, () -> connectionParams.budgets().releaseOwner(Resource.FACTORY_TASKS, 1)));
        }
    }

    private void submit(final Command command) {
        commands.add(command);
        wake();
        if (stopped.get()) {
            abandonRemaining();
        }
    }

    private void abandonRemaining() {
        Command command = commands.poll();
        while (command != null) {
            command.abandon();
            command = commands.poll();
        }
    }

    private void wake() {
        if (!wakeQueued.compareAndSet(false, true)) {
            return;
        }
        try {
            loop.execute(() -> {
                wakeQueued.set(false);
                final EngineLoop current = active;
                if (current != null) {
                    current.drive();
                }
            });
        } catch (RuntimeException e) {
            wakeQueued.set(false);
            abandonRemaining();
        }
    }

    private void failPreparation(final PreparationStage failedStage, final Throwable cause) {
        if (preparation.finish()) {
            dropEarlyRequests(true);
            confirmAttempt();
            releasePreparingSlot();
            final PreparationFailure failure =
                    new PreparationFailure(connectionParams.peerAddress(), failedStage, cause);
            notifyFailed(failure);
        }
    }

    private void confirmAttempt() {
        connectionParams.confirmAttempt();
    }

    private void completeReleased() {
        if (releasedNotified) {
            return;
        }
        releasedNotified = connectionParams.completeReleased();
    }

    private void notifyReady(final EngineLoop loop) {
        try {
            connectionParams.executeApplication(() -> connectionParams.notifyReady(facade));
        } catch (RuntimeException | Error e) {
            if (connectionParams.role() == ConnectionParams.Role.CLIENT) {
                loop.abandon();
                connectionParams.notifyRejected(new PreparationFailure(connectionParams.peerAddress(), stage, e));
            }
        }
    }

    @SuppressWarnings({"EmptyCatch", "PMD.EmptyCatchBlock"})
    @PolicyException(
            rule = "EmptyCatch",
            reason =
                    "The rejection is thrown only when the failure is already the same cause; retaining it as suppressed would be illegal.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.EmptyCatchBlock",
            reason =
                    "addSuppressed rejects only when the suppressed exception is the cause itself; there is no legal recovery.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void notifyFailed(final PreparationFailure failure) {
        try {
            connectionParams.executeApplication(() -> connectionParams.notifyFailed(failure));
        } catch (RuntimeException | Error e) {
            try {
                failure.cause().addSuppressed(e);
            } catch (IllegalArgumentException sameAsCause) {
            }
            connectionParams.notifyRejected(failure);
        }
    }

    private void activate(final EngineLoop loop, final @Nullable RequestHandler handler) {
        if (preparation.finish()) {
            publishReady(loop, handler);
        }
    }

    private void publishReady(final EngineLoop loop, final @Nullable RequestHandler handler) {
        activeHandler.set(handler);
        handlerPrepared.set(true);
        confirmAttempt();
        releasePreparingSlot();
        completeReleased();
        notifyReady(loop);
        for (Event early = earlyRequests.poll(); early != null; early = earlyRequests.poll()) {
            connectionParams.budgets().release(Resource.PREPARATION_BYTES, earlyCost(early));
            onRequestReceived(loop, early);
        }
    }

    private static long earlyCost(final Event event) {
        return (long) event.body().length + event.extensions().length + REQUEST_OVERHEAD;
    }

    private boolean holdEarlyRequest(final Event event) {
        if (!preparation.isPreparing()
                || !connectionParams.budgets().tryReserve(Resource.PREPARATION_BYTES, earlyCost(event))) {
            return false;
        }
        earlyRequests.add(event);
        return true;
    }

    private void dropEarlyRequests(final boolean refuse) {
        final Endpoint endpoint = loopEndpoint;
        for (Event early = earlyRequests.poll(); early != null; early = earlyRequests.poll()) {
            if (refuse && endpoint != null) {
                endpoint.refuseRequest(early.streamId());
            }
            connectionParams.budgets().release(Resource.PREPARATION_BYTES, earlyCost(early));
        }
    }

    private void startFactory(final EngineLoop loop) {
        final ConnectionHandlerFactory factory = connectionParams.factory;
        if (factory == null) {
            activate(loop, connectionParams.handler);
            return;
        }
        stage = PreparationStage.HANDLER_FACTORY;
        if (!connectionParams.budgets().tryReserveOwner(Resource.FACTORY_TASKS, 1)) {
            failPreparation(PreparationStage.HANDLER_FACTORY, new ResourceExhaustedException(Resource.FACTORY_TASKS));
            loop.endpoint().close(ErrorCode.INTERNAL_ERROR);
            return;
        }
        try {
            connectionParams.executeConnection(() -> runFactory(factory));
        } catch (RuntimeException | Error e) {
            connectionParams.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
            failPreparation(PreparationStage.HANDLER_FACTORY, e);
            loop.endpoint().close(ErrorCode.INTERNAL_ERROR);
        }
    }

    private void runFactory(final ConnectionHandlerFactory factory) {
        PreparedHandler prepared = null;
        Throwable failure = null;
        try {
            prepared = factory.create(facade);
        } catch (Throwable t) {
            failure = t;
        }
        submit(new FactoryCompleteCommand(prepared, failure));
    }

    private void runAuthentication(
            final long authenticationId,
            final Credentials credentials,
            final CredentialVerifier verifier,
            final long retained) {
        AuthenticationResult result = null;
        Throwable failure = null;
        try {
            result = verifier.verify(credentials);
        } catch (Throwable t) {
            failure = t;
        } finally {
            connectionParams.budgets().releaseOwner(Resource.AUTHENTICATION_TASKS, 1);
            connectionParams.budgets().release(Resource.PREPARATION_BYTES, retained);
        }
        submit(new AuthenticationCompleteCommand(authenticationId, result, failure));
    }

    private void onRequestReceived(final EngineLoop loop, final Event event) {
        final long streamId = event.streamId();
        final byte[] body = event.body();
        final byte[] wireExtensions = event.extensions();
        if (!handlerPrepared.get()) {
            if (!holdEarlyRequest(event)) {
                loop.endpoint().refuseRequest(streamId);
            }
            return;
        }
        final RequestHandler handler = activeHandler.get();
        if (handler == null) {
            loop.endpoint().respond(streamId, Status.UNIMPLEMENTED, EMPTY);
            return;
        }
        final long bytes = (long) body.length + wireExtensions.length;
        if (!reserveIncoming(bytes)) {
            loop.endpoint().refuseRequest(streamId);
            return;
        }
        final ResultCompletion<RequestEnd> ended = new ResultCompletion<>(
                connectionParams.executor,
                connectionParams.budgets().observationBudget(),
                connectionParams.budgets().ownerObservationBudget());
        final IncomingState state = new IncomingState(streamId, bytes, ended);
        final IncomingRequest request = new IncomingRequest(
                this, facade, state, event.type(), Extensions.fromWire(wireExtensions), body, ended);
        incoming.put(streamId, request);
        try {
            connectionParams.executeConnection(() -> runHandler(request, handler));
        } catch (RuntimeException | Error e) {
            incoming.remove(streamId);
            state.handlerSettled();
            returnIncoming(state);
            connectionParams.budgets().release(Resource.HANDLER_TASKS, 1);
            loop.endpoint().refuseRequest(streamId);
        }
    }

    private void onRequestReset(final Event event) {
        if (earlyRequests.removeIf(early -> {
            final boolean same = early.streamId() == event.streamId();
            if (same) {
                connectionParams.budgets().release(Resource.PREPARATION_BYTES, earlyCost(early));
            }
            return same;
        })) {
            return;
        }
        final IncomingRequest request = incoming.get(event.streamId());
        if (request != null) {
            finishIncoming(
                    request.state(), RequestEnd.peerReset(event.resetErrorCode().getAsLong()));
        }
    }

    private boolean reserveIncoming(final long bytes) {
        if (!connectionParams.budgets().tryReserve(Resource.INCOMING_REQUESTS, 1)) {
            return false;
        }
        if (!connectionParams.budgets().tryReserve(Resource.INCOMING_BYTES, bytes)) {
            connectionParams.budgets().release(Resource.INCOMING_REQUESTS, 1);
            return false;
        }
        if (!connectionParams.budgets().tryReserve(Resource.HANDLER_TASKS, 1)) {
            connectionParams.budgets().release(Resource.INCOMING_BYTES, bytes);
            connectionParams.budgets().release(Resource.INCOMING_REQUESTS, 1);
            return false;
        }
        return true;
    }

    private void returnIncoming(final IncomingState state) {
        if (state.claimCountReturn()) {
            connectionParams.budgets().release(Resource.INCOMING_REQUESTS, 1);
        }
        returnIncomingBytes(state);
    }

    private void returnIncomingBytes(final IncomingState state) {
        if (state.claimBytesReturn()) {
            connectionParams.budgets().release(Resource.INCOMING_BYTES, state.reservedBytes);
        }
    }

    private void finishIncoming(final IncomingState state, final RequestEnd end) {
        incoming.remove(state.streamId);
        returnIncoming(state);
        state.finish(end);
    }

    private void runHandler(final IncomingRequest request, final RequestHandler handler) {
        try {
            if (request.ended().isDone() || stopped.get()) {
                return;
            }
            handler.handle(request);
        } catch (Throwable t) {
            diagnoseHandlerFailure(request, t);
            request.respond(Status.INTERNAL, EMPTY);
        } finally {
            request.state().handlerSettled();
            returnIncomingBytes(request.state());
            connectionParams.budgets().release(Resource.HANDLER_TASKS, 1);
        }
    }

    @SuppressWarnings("EmptyCatch")
    @PolicyException(
            rule = "EmptyCatch",
            reason =
                    "Failure diagnostics must not throw a second exception while the request handler failure is being contained.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void diagnoseHandlerFailure(final IncomingRequest request, final Throwable failure) {
        if (LOGGER.isLoggable(Level.WARNING)) {
            try {
                LOGGER.log(Level.WARNING, "받은 요청 핸들러가 예외를 던졌다(type=" + request.type() + ")", sanitizedFailure(failure));
            } catch (RuntimeException ignored) {
            }
        }
    }

    private static Throwable sanitizedFailure(final Throwable failure) {
        final Throwable copy = new Throwable(failure.getClass().getName());
        copy.setStackTrace(failure.getStackTrace());
        final Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(failure);
        Throwable tail = copy;
        for (Throwable cause = failure.getCause(); cause != null && !seen.contains(cause); cause = cause.getCause()) {
            seen.add(cause);
            final Throwable causeCopy = new Throwable(cause.getClass().getName());
            causeCopy.setStackTrace(cause.getStackTrace());
            tail.initCause(causeCopy);
            tail = causeCopy;
        }
        return copy;
    }

    private interface Outbound {
        boolean write() throws IOException;

        boolean pending();

        boolean writingNow();

        boolean isWriting(long streamId);

        boolean finishClose(CloseReason reason) throws IOException;

        void release();
    }

    private interface Inbound {
        void offer(byte[] plain);

        void process() throws IOException;

        boolean hasBufferedBytes();

        boolean hasPendingInput();

        PreparationStage stageAfterSecurity();

        boolean upgraded();

        void release();
    }

    private final class EngineLoop {
        private final Endpoint coreEndpoint;
        final @Nullable TlsPipe tls;
        final Inbound inbound;
        final Outbound outbound;

        final long origin;
        long lastElapsed;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean finished;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private boolean abandoned;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean closedSeen;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private boolean transportGone;

        private boolean outputShutdown;
        private boolean closeStarted;

        @SuppressFBWarnings(
                value = "AT_NONATOMIC_64BIT_PRIMITIVE",
                justification = "The Netty EventLoop alone writes and reads finishDeadline.")
        @PolicyException(
                rule = "AT_NONATOMIC_64BIT_PRIMITIVE",
                reason = "The Netty EventLoop alone writes and reads finishDeadline.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private long finishDeadline;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private boolean blocked;

        private boolean reading = true;
        private @Nullable Throwable ioFailure;
        private @Nullable Throwable endCause;
        private @Nullable ScheduledFuture<?> timer;
        private long timerAtNanos;
        private @Nullable CloseReason closeReason;

        EngineLoop() throws IOException {
            this.origin = connectionParams.nanoTime();
            this.coreEndpoint = connectionParams.role() == ConnectionParams.Role.CLIENT
                    ? Endpoint.client(connectionParams.config)
                    : Endpoint.server(connectionParams.config);
            loopEndpoint = this.coreEndpoint;
            final ConnectionParams.TlsSettings security = connectionParams.tlsSettings();
            if (security == null) {
                this.tls = null;
            } else {
                final boolean alpn = !connectionParams.isWebSocketTransport();
                final SSLEngine engine;
                if (connectionParams.role() == ConnectionParams.Role.CLIENT) {
                    final String host = Objects.requireNonNull(security.clientHost);
                    engine = alpn
                            ? TlsEngines.client(security.context, host, security.clientPort)
                            : TlsEngines.clientWithoutAlpn(security.context, host, security.clientPort);
                } else {
                    engine =
                            alpn ? TlsEngines.server(security.context) : TlsEngines.serverWithoutAlpn(security.context);
                }
                this.tls = new TlsPipe(
                        engine,
                        security.sizes,
                        connectionParams.allocator,
                        Objects.requireNonNull(channel.get())::writeAttempt,
                        alpn);
            }
            if (connectionParams.isWebSocketTransport()) {
                final MessageWire wire = createWire();
                if (connectionParams.role() == ConnectionParams.Role.CLIENT) {
                    wire.start();
                }
                this.inbound = new MessageInbound(wire);
                this.outbound = new MessageOutbound(wire);
            } else {
                this.inbound = new StreamInbound();
                this.outbound = new StreamOutbound();
            }
        }

        private MessageWire createWire() throws IOException {
            final int maxMessage = (int) connectionParams.maxFrameSize;
            final String path = Objects.requireNonNull(connectionParams.webSocketPath());
            if (connectionParams.role() == ConnectionParams.Role.SERVER) {
                return WireFactory.server(path, maxMessage);
            }
            final InetSocketAddress target = (InetSocketAddress) connectionParams.peerAddress();
            try {
                final URI uri = new URI(
                        connectionParams.hasTls() ? "wss" : "ws",
                        null,
                        target.getHostString(),
                        target.getPort(),
                        path,
                        null,
                        null);
                return WireFactory.client(uri, maxMessage);
            } catch (URISyntaxException e) {
                throw new IOException("연결 주소로 WebSocket 주소를 만들 수 없다: " + target, e);
            }
        }

        void accept(final byte[] bytes) {
            try {
                if (tls != null) {
                    tls.feed(bytes);
                    moveDecrypted();
                } else {
                    inbound.offer(bytes);
                }
            } catch (IOException e) {
                transportFailed(e);
            }
            drive();
        }

        private void moveDecrypted() {
            byte[] plain = Objects.requireNonNull(tls).pollPlain();
            while (plain != null) {
                inbound.offer(plain);
                plain = tls.pollPlain();
            }
        }

        void cancelAttempt() {
            if (preparation.isPreparing()) {
                final ConnectionAttemptCancelledException cancelled = new ConnectionAttemptCancelledException();
                endCause = cancelled;
                failPreparation(stage, cancelled);
                coreEndpoint.disconnect();
            }
        }

        Endpoint endpoint() {
            return coreEndpoint;
        }

        void drive() {
            if (stopped.get()) {
                return;
            }
            try {
                step();
            } catch (IOException e) {
                transportFailed(e);
                collectEvents();
            } catch (RuntimeException e) {
                abort(e);
            }
            if (finished) {
                cancelTimer();
                closeChannel();
            } else {
                updateRead();
                scheduleTimer();
            }
        }

        private void step() throws IOException {
            if (tls != null) {
                tls.pump();
                moveDecrypted();
                if (tls.peerEnded() && !inbound.hasBufferedBytes()) {
                    transportFailed(new EOFException("상대가 TLS를 끝냈다"));
                }
            }
            inbound.process();
            advanceClock();
            runCommands();
            if (abortRequested.get()) {
                coreEndpoint.disconnect();
                finished = true;
            }
            checkPreparation();
            collectEvents();
            writeOutputs();
            collectEvents();
            blocked = outbound.pending() || (tls != null && tls.pendingOutput());
            finishClosing();
        }

        void advanceClock() {
            final long elapsed = Math.max(lastElapsed, connectionParams.nanoTime() - origin);
            lastElapsed = elapsed;
            coreEndpoint.advanceTo(elapsed);
        }

        private void runCommands() {
            Command command = commands.poll();
            while (command != null) {
                command.execute(this);
                command = commands.poll();
            }
        }

        private void updateRead() {
            final boolean want = !transportGone
                    && !inbound.hasPendingInput()
                    && (tls == null || tls.canAcceptRead())
                    && !backlogged();
            if (want != reading) {
                reading = want;
                Objects.requireNonNull(channel.get()).config().setAutoRead(want);
            }
        }

        private boolean backlogged() {
            return coreEndpoint.pendingOutputBytes()
                    > WriteQueueLimit.of(
                            coreEndpoint.peerMaxFrameSize(),
                            coreEndpoint.peerMaxConcurrentStreams(),
                            coreEndpoint.ownMaxConcurrentStreams(),
                            connectionParams.writeQueueBytes);
        }

        private long waitLimitNanos() {
            long limitNanos = Long.MAX_VALUE;
            final OptionalLong next = coreEndpoint.nextDeadlineNanos();
            if (next.isPresent()) {
                limitNanos = next.getAsLong() - (connectionParams.nanoTime() - origin);
            }
            if (preparation.isPreparing()) {
                limitNanos = Math.min(limitNanos, connectionParams.prepareByNanos - connectionParams.nanoTime());
            }
            if (closedSeen) {
                limitNanos = Math.min(limitNanos, finishDeadline - connectionParams.nanoTime());
            }
            if (blocked) {
                limitNanos = Math.min(limitNanos, WRITE_RETRY_NANOS);
            }
            return limitNanos;
        }

        private void scheduleTimer() {
            final long limit = waitLimitNanos();
            if (limit == Long.MAX_VALUE) {
                cancelTimer();
                return;
            }
            final long delayNanos = limit <= 0 ? 0 : limit;
            final long timerDeadline = connectionParams.nanoTime() + delayNanos;
            final ScheduledFuture<?> current = timer;
            if (current != null && !current.isDone() && timerAtNanos - timerDeadline <= 0) {
                return;
            }
            cancelTimer();
            timerAtNanos = timerDeadline;
            try {
                timer = loop.schedule(this::onTimer, delayNanos / NANOS_PER_MILLI + 1, TimeUnit.MILLISECONDS);
            } catch (RuntimeException e) {
                timer = null;
            }
        }

        private void cancelTimer() {
            final ScheduledFuture<?> current = timer;
            if (current != null) {
                current.cancel(false);
                timer = null;
            }
        }

        private void onTimer() {
            timer = null;
            drive();
        }

        private boolean writeOutputs() throws IOException {
            return outbound.write();
        }

        private final class StreamInbound implements Inbound {

            private final Queue<byte[]> inputQueue;
            private byte[] input;

            @SuppressFBWarnings(
                    value = {"AT_STALE_THREAD_WRITE_OF_PRIMITIVE", "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE"},
                    justification = "StreamInbound.offer and process run on the same owning Netty EventLoop.")
            @PolicyException(
                    rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                    reason = "StreamInbound.offer and process run on the same owning Netty EventLoop.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            @PolicyException(
                    rule = "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE",
                    reason = "StreamInbound.offer and process run on the same owning Netty EventLoop.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            private int inputPos;

            StreamInbound() {
                inputQueue = new ArrayDeque<>();
                input = EMPTY;
            }

            @Override
            public void offer(final byte[] plain) {
                inputQueue.add(plain);
            }

            @Override
            public boolean hasBufferedBytes() {
                return !inputQueue.isEmpty() || inputPos < input.length;
            }

            @Override
            public boolean hasPendingInput() {
                return hasBufferedBytes();
            }

            @Override
            public PreparationStage stageAfterSecurity() {
                return PreparationStage.HELLO;
            }

            @Override
            public boolean upgraded() {
                return true;
            }

            @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
            @PolicyException(
                    rule = "PMD.UncommentedEmptyMethodBody",
                    reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            @Override
            public void release() {}

            @Override
            public void process() throws IOException {
                while (!transportGone && !abandoned) {
                    if (inputPos >= input.length) {
                        final byte[] next = inputQueue.poll();
                        if (next == null) {
                            return;
                        }
                        input = next;
                        inputPos = 0;
                    }
                    final ReceiveProgress progress = coreEndpoint.receiveBounded(
                            input, inputPos, input.length - inputPos, MAX_STEP_UNITS, collectionSpace);
                    inputPos += progress.consumed();
                    collectEvents();
                    if (closedSeen) {
                        inputPos = input.length;
                        inputQueue.clear();
                        return;
                    }
                    if (progress.collectionRequired()) {
                        final boolean progressed = writeOutputs();
                        collectEvents();
                        if (!progressed) {
                            return;
                        }
                    } else if (progress.consumed() == 0) {
                        return;
                    }
                }
            }
        }

        private final class MessageInbound implements Inbound {
            private final MessageWire messages;
            private final Queue<byte[]> inputQueue = new ArrayDeque<>();
            private @Nullable WireMessage pendingMessage;

            private MessageInbound(final MessageWire messages) {
                this.messages = messages;
            }

            @Override
            public void offer(final byte[] plain) {
                inputQueue.add(plain);
            }

            @Override
            public boolean hasBufferedBytes() {
                return !inputQueue.isEmpty();
            }

            @Override
            public boolean hasPendingInput() {
                return !inputQueue.isEmpty() || pendingMessage != null || messages.hasMessages();
            }

            @Override
            public PreparationStage stageAfterSecurity() {
                return PreparationStage.UPGRADE;
            }

            @Override
            public boolean upgraded() {
                return messages.established();
            }

            @Override
            public void release() {
                messages.release();
            }

            @Override
            public void process() throws IOException {
                while (!transportGone && !abandoned) {
                    WireMessage message = pendingMessage;
                    if (message == null) {
                        message = messages.pollMessage();
                    }
                    if (message == null) {
                        final byte[] chunk = inputQueue.poll();
                        if (chunk == null) {
                            return;
                        }
                        try {
                            messages.feed(chunk);
                            if (stage == PreparationStage.UPGRADE && messages.established()) {
                                stage = PreparationStage.HELLO;
                            }
                        } catch (WireUpgradeException e) {
                            transportFailed(
                                    new WebSocketUpgradeException(String.valueOf(e.getMessage()), e.httpStatus(), e));
                            return;
                        }
                        continue;
                    }
                    pendingMessage = null;
                    if (message.kind() == WireMessage.Kind.PEER_CLOSED) {
                        transportFailed(new EOFException("상대가 WebSocket Close를 보냈다"));
                        return;
                    }
                    if (closedSeen) {
                        continue;
                    }
                    final ReceiveProgress progress = message.kind() == WireMessage.Kind.BINARY
                            ? coreEndpoint.receiveUnit(message.bytes(), 0, message.length(), collectionSpace)
                            : coreEndpoint.receiveUnsupportedInput(collectionSpace);
                    collectEvents();
                    if (progress.collectionRequired()) {
                        pendingMessage = message;
                        final boolean progressed = writeOutputs();
                        collectEvents();
                        if (!progressed) {
                            return;
                        }
                    }
                }
            }
        }

        private final class StreamOutbound implements Outbound {

            private @Nullable EndpointOutput writing;
            private byte[] writingBytes;

            @SuppressFBWarnings(
                    value = {"AT_STALE_THREAD_WRITE_OF_PRIMITIVE", "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE"},
                    justification = "StreamOutbound.write runs only as part of the owning Netty EventLoop drive step.")
            @PolicyException(
                    rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                    reason = "StreamOutbound.write runs only as part of the owning Netty EventLoop drive step.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            @PolicyException(
                    rule = "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE",
                    reason = "StreamOutbound.write runs only as part of the owning Netty EventLoop drive step.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            private int writingOffset;

            private @Nullable ByteBuf writingBuffer;

            StreamOutbound() {
                writingBytes = EMPTY;
            }

            @Override
            public boolean write() throws IOException {
                boolean progressed = false;
                for (; ; ) {
                    final EndpointOutput output = coreEndpoint.nextOutput();
                    if (output == null) {
                        release();
                        returnAllHeldBytes();
                        return true;
                    }
                    if (writing == null || writing.id() != output.id()) {
                        release();
                        writing = output;
                        writingBytes = output.readOnlyBytes();
                        writingOffset = 0;
                        if (tls == null) {
                            final ByteBuf buffer = connectionParams.allocateDirectBuffer(writingBytes.length);
                            buffer.writeBytes(writingBytes);
                            writingBuffer = buffer;
                        }
                    }
                    final int remaining = writingBytes.length - writingOffset;
                    final int count = writeSome(remaining);
                    if (count > 0) {
                        coreEndpoint.outputProgress(output.id(), count);
                        writingOffset += count;
                        progressed = true;
                        if (writingOffset == writingBytes.length) {
                            release();
                        }
                    }
                    if (count == 0 || (tls == null && count < remaining)) {
                        return progressed;
                    }
                }
            }

            private int writeSome(final int remaining) throws IOException {
                if (tls != null) {
                    return tls.writePlain(writingBytes, writingOffset, remaining);
                }
                final ByteBuf buffer = Objects.requireNonNull(writingBuffer);
                final int count = Objects.requireNonNull(channel.get()).writeAttempt(buffer.nioBuffer());
                buffer.skipBytes(count);
                return count;
            }

            @Override
            public boolean pending() {
                return writing != null || coreEndpoint.nextOutput() != null;
            }

            @Override
            public boolean writingNow() {
                return writing != null;
            }

            @Override
            public boolean isWriting(final long streamId) {
                return writing != null && writing.applicationStreamId() == streamId;
            }

            @Override
            public boolean finishClose(CloseReason reason) {
                return true;
            }

            @Override
            public void release() {
                final EndpointOutput released = writing;
                writing = null;
                writingBytes = EMPTY;
                if (released != null) {
                    returnHeldBytes(released.applicationStreamId());
                }
                final ByteBuf buffer = writingBuffer;
                if (buffer != null) {
                    writingBuffer = null;
                    buffer.release();
                }
            }
        }

        private final class MessageOutbound implements Outbound {
            private final MessageWire messages;
            private byte @Nullable [] pendingBytes;

            private int pendingOffset;

            private MessageOutbound(final MessageWire messages) {
                this.messages = messages;
            }

            @Override
            public boolean write() throws IOException {
                boolean progressed = false;
                for (; ; ) {
                    if (!flush()) {
                        return progressed;
                    }
                    if (!messages.established()) {
                        return true;
                    }
                    final EndpointOutput output = coreEndpoint.nextOutput();
                    if (output == null) {
                        returnAllHeldBytes();
                        return true;
                    }
                    final byte[] frame = output.readOnlyBytes();
                    messages.sendMessage(frame);
                    coreEndpoint.outputProgress(output.id(), frame.length);
                    returnHeldBytes(output.applicationStreamId());
                    progressed = true;
                }
            }

            private boolean flush() throws IOException {
                for (; ; ) {
                    byte[] bytes = pendingBytes;
                    if (bytes == null) {
                        bytes = messages.pollWire();
                        if (bytes.length == 0) {
                            return true;
                        }
                        pendingBytes = bytes;
                        pendingOffset = 0;
                    }
                    final int remaining = bytes.length - pendingOffset;
                    final int count = tls != null
                            ? tls.writePlain(bytes, pendingOffset, remaining)
                            : Objects.requireNonNull(channel.get())
                                    .writeAttempt(ByteBuffer.wrap(bytes, pendingOffset, remaining));
                    pendingOffset += count;
                    if (pendingOffset == bytes.length) {
                        pendingBytes = null;
                    } else if (count == 0 || tls == null) {
                        return false;
                    }
                }
            }

            @Override
            public boolean pending() {
                return pendingBytes != null
                        || (messages.established() && coreEndpoint.nextOutput() != null)
                        || messages.wirePending();
            }

            @Override
            public boolean writingNow() {
                return false;
            }

            @Override
            public boolean isWriting(long streamId) {
                return false;
            }

            @Override
            public boolean finishClose(final CloseReason reason) throws IOException {
                if (messages.established()) {
                    final int status = WebSocketStatus.of(reason);
                    if (status != WebSocketStatus.NONE) {
                        messages.sendClose(status);
                    }
                    return flush();
                }
                return true;
            }

            @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
            @PolicyException(
                    rule = "PMD.UncommentedEmptyMethodBody",
                    reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            @Override
            public void release() {}
        }

        private void collectEvents() {
            for (; ; ) {
                final List<Event> batch = coreEndpoint.drainEvents(1024);
                if (batch.isEmpty()) {
                    return;
                }
                for (final Event event : batch) {
                    dispatch(event);
                }
            }
        }

        void abandon() {
            abandoned = true;
            coreEndpoint.disconnect();
            finished = true;
        }

        private void dispatch(final Event event) {
            if (abandoned && event.kind() != Event.Kind.CLOSED && event.kind() != Event.Kind.RESULT) {
                return;
            }
            switch (event.kind()) {
                case RESULT:
                    onResult(event);
                    break;
                case REQUEST_RECEIVED:
                    onRequestReceived(this, event);
                    break;
                case REQUEST_RESET:
                    onRequestReset(event);
                    break;
                case AUTHENTICATED:
                    onClientAuthenticated(event);
                    break;
                case AUTHENTICATION_REQUIRED:
                    onAuthenticationRequired(event);
                    break;
                case CLOSED:
                    onClosed(event);
                    break;
            }
        }

        private void onResult(final Event event) {
            final OutgoingEntry entry = pending.remove(event.ticket().getAsLong());
            if (entry != null) {
                entry.finish(
                        event.status(),
                        map(event.certainty().get()),
                        event.body(),
                        isBeingWritten(event.streamId()) ? event.streamId() : OutgoingEntry.NO_STREAM);
            }
        }

        private boolean isBeingWritten(final long streamId) {
            return streamId > 0 && outbound.isWriting(streamId);
        }

        private void onClientAuthenticated(final Event event) {
            facade.announcedCredentialLifetime(event.credentialLifetime());
            final Object principal =
                    tls != null ? tls.peerPrincipalOr(connectionParams.peerAddress()) : connectionParams.peerAddress();
            facade.authenticated(new AuthenticatedPeer(principal, connectionParams.peerAddress()));
            activate(this, connectionParams.handler);
        }

        private void onAuthenticationRequired(final Event event) {
            stage = PreparationStage.AUTHENTICATION;
            final CredentialVerifier verifier = Objects.requireNonNull(connectionParams.verifier);
            final long authenticationId = event.authenticationId();
            final long retained = (long) event.authenticationMechanism().get().length() + event.body().length;
            if (!connectionParams.budgets().tryReserve(Resource.PREPARATION_BYTES, retained)) {
                rejectAuthentication(authenticationId, new ResourceExhaustedException(Resource.PREPARATION_BYTES));
                return;
            }
            final Credentials credentials =
                    Credentials.of(event.authenticationMechanism().get(), event.body());
            if (!connectionParams.budgets().tryReserveOwner(Resource.AUTHENTICATION_TASKS, 1)) {
                connectionParams.budgets().release(Resource.PREPARATION_BYTES, retained);
                rejectAuthentication(authenticationId, new ResourceExhaustedException(Resource.AUTHENTICATION_TASKS));
                return;
            }
            try {
                connectionParams.executeConnection(
                        () -> runAuthentication(authenticationId, credentials, verifier, retained));
            } catch (RuntimeException | Error e) {
                connectionParams.budgets().releaseOwner(Resource.AUTHENTICATION_TASKS, 1);
                connectionParams.budgets().release(Resource.PREPARATION_BYTES, retained);
                rejectAuthentication(authenticationId, e);
            }
        }

        private void rejectAuthentication(final long authenticationId, final Throwable cause) {
            coreEndpoint.completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
            failPreparation(PreparationStage.AUTHENTICATION, cause);
        }

        private void onClosed(final Event event) {
            final CloseReason reason = event.closeReason().get();
            final Throwable cause = ioFailure != null ? ioFailure : endCause;
            final CloseNotice notice = notice(reason, cause);
            finalNotice = notice;
            finishDeadline = Saturating.add(connectionParams.nanoTime(), connectionParams.closeFinishNanos);
            closedSeen = true;
            closeReason = reason;
            if (preparation.isPreparing()) {
                final PreparationStage failedStage =
                        isAuthenticationEnd(reason) ? PreparationStage.AUTHENTICATION : stage;
                failPreparation(failedStage, cause != null ? cause : new ConnectionEndedException(notice));
            }
            if (transportGone || reason.kind() == CloseReason.Kind.DISCONNECTED) {
                finished = true;
            }
        }

        private boolean isAuthenticationEnd(final CloseReason reason) {
            return reason.errorCode() == ErrorCode.UNAUTHENTICATED
                    || (connectionParams.role() == ConnectionParams.Role.CLIENT
                            && reason.errorCode() == ErrorCode.INTERNAL_ERROR
                            && peerSent(reason));
        }

        private CloseNotice notice(final CloseReason reason, final @Nullable Throwable cause) {
            switch (reason.kind()) {
                case CLOSE:
                    return CloseNotice.close(sender(reason));
                case ERROR_CLOSE:
                    return CloseNotice.errorClose(reason.errorCode(), sender(reason), cause);
                default:
                    return CloseNotice.disconnected(cause);
            }
        }

        private boolean peerSent(final CloseReason reason) {
            return reason.sender().equals(Optional.of(CloseReason.Sender.PEER));
        }

        private CloseNotice.Sender sender(final CloseReason reason) {
            return peerSent(reason) ? CloseNotice.Sender.PEER : CloseNotice.Sender.LOCAL;
        }

        void transportFailed(final Throwable cause) {
            transportGone = true;
            if (closedSeen) {
                finished = true;
                return;
            }
            if (ioFailure == null) {
                ioFailure = cause;
            }
            coreEndpoint.disconnect();
        }

        private void checkPreparation() {
            if (!preparation.isPreparing()) {
                return;
            }
            if (stage == PreparationStage.SECURITY
                    && Objects.requireNonNull(tls).handshakeComplete()) {
                stage = inbound.stageAfterSecurity();
            }
            if (stage == PreparationStage.UPGRADE && inbound.upgraded()) {
                stage = PreparationStage.HELLO;
            }
            if (connectionParams.nanoTime() - connectionParams.prepareByNanos >= 0) {
                final PreparationDeadlineExceededException deadline = new PreparationDeadlineExceededException();
                endCause = deadline;
                failPreparation(stage, deadline);
                coreEndpoint.disconnect();
            }
        }

        private void finishClosing() throws IOException {
            if (!closedSeen || finished) {
                return;
            }
            if (connectionParams.nanoTime() - finishDeadline >= 0) {
                finished = true;
                return;
            }
            if (outputShutdown || outbound.writingNow() || coreEndpoint.nextOutput() != null) {
                return;
            }
            if (!outbound.finishClose(Objects.requireNonNull(closeReason))) {
                blocked = true;
                return;
            }
            if (tls != null) {
                if (tls.pendingOutput()) {
                    return;
                }
                if (!closeStarted) {
                    closeStarted = true;
                    tls.shutdownOutput();
                    blocked = tls.pendingOutput();
                    if (blocked) {
                        return;
                    }
                }
            }
            outputShutdown = true;
            Objects.requireNonNull(channel.get()).shutdownOutputNow();
        }

        void channelClosed() {
            transportGone = true;
            cancelTimer();
            try {
                if (!closedSeen) {
                    ioFailure = new EOFException("채널이 닫혔다");
                    coreEndpoint.disconnect();
                }
                collectEvents();
            } finally {
                outbound.release();
                returnAllHeldBytes();
                inbound.release();
                if (tls != null) {
                    tls.release();
                }
            }
        }

        void abort(final Throwable original) {
            endCause = original;
            try {
                coreEndpoint.disconnect();
                collectEvents();
            } catch (RuntimeException e) {
                original.addSuppressed(e);
            }
            finished = true;
        }
    }

    private static Certainty map(final io.github.ppzxc.strand.core.internal.Certainty certainty) {
        switch (certainty) {
            case RESPONSE:
                return Certainty.RESPONSE;
            case NOT_PROCESSED:
                return Certainty.NOT_PROCESSED;
            default:
                return Certainty.UNKNOWN;
        }
    }

    private final class OutgoingEntry {
        static final long NO_TICKET = -1L;
        static final long NO_STREAM = 0L;

        final ResultCompletion<RequestResult> result;
        final int type;

        byte[] extensions;

        byte[] payload;

        final long bytes;
        final long deadlineAtNanos;
        long ticket = NO_TICKET;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "The API thread sets reserved before publishing RequestCommand; only its single queue consumer reads or clears it, and callers do not access this field.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "The API thread sets reserved before publishing RequestCommand; only its single queue consumer reads or clears it, and callers do not access this field.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean reserved;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "request() supplies a fresh wire encoding and defensive payload copy to this private entry.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        OutgoingEntry(
                final ResultCompletion<RequestResult> result,
                final int type,
                final byte[] extensions,
                final byte[] payload,
                final long bytes,
                final long deadlineAtNanos) {
            this.result = result;
            this.type = type;
            this.extensions = extensions;
            this.payload = payload;
            this.bytes = bytes;
            this.deadlineAtNanos = deadlineAtNanos;
        }

        boolean isDone() {
            return result.isDone();
        }

        void finish(final int status, final Certainty certainty, final byte[] body) {
            finish(status, certainty, body, NO_STREAM);
        }

        void finish(final int status, final Certainty certainty, final byte[] body, final long heldStreamId) {
            releaseBody();
            if (heldStreamId != NO_STREAM && reserved) {
                reserved = false;
                connectionParams.budgets().release(Resource.OUTGOING_REQUESTS, 1);
                holdBytes(heldStreamId, Resource.OUTGOING_BYTES, bytes);
            } else {
                returnReservation();
            }
            result.complete(new RequestResult(status, certainty, body));
        }

        void finishLocally(final int status, final @Nullable Certainty certainty, final @Nullable Resource exhausted) {
            releaseBody();
            returnReservation();
            result.complete(
                    exhausted != null
                            ? RequestResult.resourceExhausted(exhausted)
                            : new RequestResult(status, Objects.requireNonNull(certainty), EMPTY));
        }

        void releaseBody() {
            extensions = EMPTY;
            payload = EMPTY;
        }

        private void returnReservation() {
            if (reserved) {
                reserved = false;
                releaseOutgoing(bytes);
            }
        }
    }
}
