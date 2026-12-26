package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.channel.ChannelException;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.EventLoop;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class ClientConnect {
    private final EngineState state;
    private final ConnectionParams params;
    private final EventLoop eventLoop;
    private final ConnectionTeardown teardown;
    private final ChannelSetup setup;
    private final ConnectTargets connectTargets;

    ClientConnect(
            final EngineState state,
            final ConnectionParams params,
            final ConnectionTeardown teardown,
            final ChannelSetup setup,
            final ConnectTargets connectTargets) {
        this.state = state;
        this.params = params;
        this.eventLoop = params.eventLoop();
        this.teardown = teardown;
        this.setup = setup;
        this.connectTargets = connectTargets;
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void startClient(final InetSocketAddress target) {
        setup.armPreparationTimer();
        if (target.isUnresolved()) {
            if (params.budgets().tryReserveOwner(Resource.RESOLVE_TASKS, 1)) {
                try {
                    params.executeApplication(() -> resolveThenConnect(target));
                } catch (RuntimeException | Error e) {
                    params.budgets().releaseOwner(Resource.RESOLVE_TASKS, 1);
                    setup.setupFailed(e);
                }
            } else {
                setup.setupFailed(new IOException(new ResourceExhaustedException(Resource.RESOLVE_TASKS)));
            }
        } else {
            state.runOnLoop(() -> connectTo(Collections.singletonList(target), 0));
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void resolveThenConnect(final InetSocketAddress target) {
        InetAddress[] addresses = null;
        Throwable failure = null;
        try {
            addresses = params.resolve(target.getHostString());
        } catch (Throwable t) {
            failure = t;
        } finally {
            params.budgets().releaseOwner(Resource.RESOLVE_TASKS, 1);
        }
        if (failure != null) {
            setup.setupFailed(failure);
        } else {
            final List<InetSocketAddress> targets = new ArrayList<>();
            for (final InetAddress each : addresses == null ? new InetAddress[0] : addresses) {
                targets.add(new InetSocketAddress(each, target.getPort()));
            }
            if (targets.isEmpty()) {
                setup.setupFailed(new UnknownHostException(target.getHostString()));
            } else {
                long bytes = 0;
                for (final InetSocketAddress each : targets) {
                    bytes += each.getAddress().getAddress().length;
                }
                final long reserve = bytes;
                state.runOnLoop(() -> connectTo(targets, reserve));
            }
        }
    }

    private void connectTo(final List<InetSocketAddress> targets, final long bytes) {
        if (teardown.attemptEnded()) {
            return;
        }
        if (params.hasPreparationBytes()) {
            if (!params.tryReservePreparationBytes(bytes)) {
                setup.setupFailed(new ResourceExhaustedException(Resource.PREPARATION_BYTES));
                return;
            }
            connectTargets.setResolvedBytes(bytes);
        }
        connectTargets.addAll(targets);
        connectNext();
    }

    private void connectNext() {
        final InetSocketAddress target = connectTargets.next();
        final long remaining = params.prepareByNanos - params.nanoTime();
        if (remaining <= 0) {
            setup.setupFailed(new PreparationDeadlineExceededException());
        } else {
            final StrandChannel current = state.currentChannel();
            current.config().setConnectTimeoutMillis((int)
                    Math.min(remaining / EngineState.NANOS_PER_MILLI + 1, Integer.MAX_VALUE));
            final ChannelFuture registration = setup.registerChannel(current);
            if (registration != null) {
                listenForConnect(registration, current, target);
            }
        }
    }

    private void listenForConnect(
            final ChannelFuture registration, final StrandChannel current, final InetSocketAddress target) {
        registration.addListener((ChannelFutureListener) future -> {
            if (future.isSuccess()) {
                current.connect(target, params.localAddress).addListener((ChannelFutureListener) connected -> {
                    if (!connected.isSuccess()) {
                        connectFailed(current, connected.cause());
                    }
                });
            } else {
                setup.setupFailed(future.cause());
            }
        });
    }

    @SuppressWarnings("FutureReturnValueIgnored")
    private void connectFailed(final StrandChannel failed, final Throwable cause) {
        if (teardown.attemptEnded()) {
            return;
        }
        if (connectTargets.isEmpty()) {
            setup.setupFailed(cause);
            return;
        }
        try {
            final StrandChannel next = params.openChannel();
            next.config().setTcpNoDelay(true);
            state.replaceChannel(next);
            setup.installChannel(next);
            failed.close();
            connectNextAfter(failed);
        } catch (ChannelException e) {
            setup.setupFailed(e);
        }
    }

    private void connectNextAfter(final StrandChannel failed) {
        if (params.localAddress != null && failed.socketHeld() && !eventLoop.isShuttingDown()) {
            eventLoop
                    .schedule(() -> {}, EngineState.WRITE_RETRY_NANOS, TimeUnit.NANOSECONDS)
                    .addListener(waited -> connectNextAfter(failed));
        } else if (!teardown.attemptEnded()) {
            connectNext();
        }
    }
}
