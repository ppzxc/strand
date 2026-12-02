package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.FixedRecvByteBufAllocator;
import io.netty.util.ReferenceCountUtil;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Logger;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "The engine drives the socket through netty.internal channels, TLS, WebSocket, and budget types.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class ConnectionEngine extends EngineLoops {
    static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.netty");
    static final byte[] EMPTY = new byte[0];

    ConnectionEngine(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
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

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Any failure while scheduling name resolution must release the resolve slot and fail setup.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void startClient(final InetSocketAddress target) {
        connectionParams.bindAttempt(this);
        armPreparationTimer();
        if (target.isUnresolved()) {
            if (connectionParams.budgets().tryReserveOwner(Resource.RESOLVE_TASKS, 1)) {
                try {
                    connectionParams.executeApplication(() -> resolveThenConnect(target));
                } catch (RuntimeException | Error e) {
                    connectionParams.budgets().releaseOwner(Resource.RESOLVE_TASKS, 1);
                    setupFailed(e);
                }
            } else {
                setupFailed(new IOException(new ResourceExhaustedException(Resource.RESOLVE_TASKS)));
            }
        } else {
            runOnLoop(() -> connectTo(Collections.singletonList(target), 0));
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Name resolution can fail with any throwable, and every failure must still release the resolve slot and fail setup.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void resolveThenConnect(final InetSocketAddress target) {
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
        } else {
            final List<InetSocketAddress> targets = new ArrayList<>();
            for (final InetAddress each : addresses == null ? new InetAddress[0] : addresses) {
                targets.add(new InetSocketAddress(each, target.getPort()));
            }
            if (targets.isEmpty()) {
                setupFailed(new UnknownHostException(target.getHostString()));
            } else {
                long bytes = 0;
                for (final InetSocketAddress each : targets) {
                    bytes += each.getAddress().getAddress().length;
                }
                final long reserve = bytes;
                runOnLoop(() -> connectTo(targets, reserve));
            }
        }
    }

    void connectTo(final List<InetSocketAddress> targets, final long bytes) {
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

    void connectNext() {
        final InetSocketAddress target = pendingTargets.remove();
        final long remaining = connectionParams.prepareByNanos - connectionParams.nanoTime();
        if (remaining <= 0) {
            setupFailed(new PreparationDeadlineExceededException());
        } else {
            final StrandChannel current = Objects.requireNonNull(channel.get());
            current.config()
                    .setConnectTimeoutMillis((int) Math.min(remaining / NANOS_PER_MILLI + 1, Integer.MAX_VALUE));
            final ChannelFuture registration = registerChannel(current);
            if (registration != null) {
                listenForConnect(registration, current, target);
            }
        }
    }

    void listenForConnect(
            final ChannelFuture registration, final StrandChannel current, final InetSocketAddress target) {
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
    void connectFailed(final StrandChannel failed, final Throwable cause) {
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

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Every failure while creating the engine loop must record the cause and close the channel.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void onActive() {
        if (stopped.get() || active != null) {
            return;
        }
        pendingTargets.clear();
        releaseResolvedBytes();
        try {
            stage = connectionParams.hasTls()
                    ? PreparationStage.SECURITY
                    : connectionParams.isWebSocketTransport() ? PreparationStage.UPGRADE : PreparationStage.HELLO;
            final ConnectionEngine.EngineLoop created = new EngineLoop();
            active = created;
            created.drive();
        } catch (IOException | RuntimeException e) {
            connectFailure = e;
            finalNotice = CloseNotice.disconnected(e);
            closeChannel();
        }
    }

    void shutdownClose() {
        connectionParams.cancelAttempt();
        close();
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

    final class EngineLoop extends LoopC {
        EngineLoop() throws IOException {
            super();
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

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        @PolicyException(
                rule = "PMD.AvoidCatchingGenericException",
                reason = "Every unchecked failure while driving the connection must abort the endpoint.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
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

        private void runCommands() {
            Command command = commands.poll();
            while (command != null) {
                command.execute(this);
                command = commands.poll();
            }
        }

        @Override
        void onTimer() {
            timer = Optional.empty();
            drive();
        }

        @Override
        void collectEvents() {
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

        private void dispatch(final Event event) {
            if (abandoned && event.kind() != Event.Kind.CLOSED && event.kind() != Event.Kind.RESULT) {
                return;
            }
            if (event.kind() == Event.Kind.RESULT
                    || event.kind() == Event.Kind.REQUEST_RECEIVED
                    || event.kind() == Event.Kind.REQUEST_RESET) {
                dispatchRequest(event);
            } else {
                dispatchSession(event);
            }
        }

        private void dispatchRequest(final Event event) {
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
                default:
                    break;
            }
        }

        private void dispatchSession(final Event event) {
            switch (event.kind()) {
                case AUTHENTICATED:
                    onClientAuthenticated(event);
                    break;
                case AUTHENTICATION_REQUIRED:
                    onAuthenticationRequired(event);
                    break;
                case CLOSED:
                    onClosed(event);
                    break;
                default:
                    break;
            }
        }

        private void onClientAuthenticated(final Event event) {
            facade.announcedCredentialLifetime(event.credentialLifetime());
            final Object principal =
                    tls != null ? tls.peerPrincipalOr(connectionParams.peerAddress()) : connectionParams.peerAddress();
            facade.authenticated(new AuthenticatedPeer(principal, connectionParams.peerAddress()));
            activate(this, connectionParams.handler);
        }
    }
}
