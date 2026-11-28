package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.Passage;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.StandardSocketOptions;
import java.net.UnknownHostException;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.Nullable;

final class TcpConnector implements ConnectionParams.PassageOpener {

    @FunctionalInterface
    interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private final ConnectionBudgets budgets;
    private final InetSocketAddress address;
    private final @Nullable SSLContext tlsContext;
    private final Resolver resolver;
    private final Executor executor;
    private final ConnectAttemptState state;
    private final PreparationBytes preparationBytes;
    private final LongSupplier nanoClock;

    TcpConnector(
            final ConnectionBudgets budgets,
            final InetSocketAddress address,
            final @Nullable SSLContext tlsContext,
            final Resolver resolver,
            final Executor executor,
            final ConnectAttemptState state,
            final PreparationBytes preparationBytes,
            final LongSupplier nanoClock) {
        this.budgets = budgets;
        this.address = address;
        this.tlsContext = tlsContext;
        this.resolver = resolver;
        this.executor = executor;
        this.state = state;
        this.preparationBytes = preparationBytes;
        this.nanoClock = nanoClock;
    }

    @Override
    public Passage open(final long remainingNanos) throws IOException {
        final long deadline = Saturating.add(nanoClock.getAsLong(), remainingNanos);
        final long[] resolvedBytes = new long[1];
        try {
            return open(deadline, resolvedBytes);
        } finally {

            preparationBytes.release(resolvedBytes[0]);
        }
    }

    private Passage open(final long deadline, final long[] resolvedBytes) throws IOException {
        IOException last = null;
        for (final InetSocketAddress target : targets(deadline, resolvedBytes)) {
            final long remaining = deadline - nanoClock.getAsLong();
            if (remaining <= 0) {
                throw new SocketTimeoutException("준비 기한 안에 연결하지 못했다");
            }
            try {
                return connect(target, remaining);
            } catch (IOException e) {
                if (state.cancelRequested()) {
                    throw e;
                }
                last = e;
            }
        }
        throw last != null ? last : new UnknownHostException(address.getHostString());
    }

    private Passage connect(final InetSocketAddress target, final long remainingNanos) throws IOException {
        final SocketChannel channel = SocketChannel.open();
        state.registerAbort(() -> PassageFactory.closeQuietly(channel));
        try {
            channel.setOption(StandardSocketOptions.TCP_NODELAY, true);
            channel.socket().connect(target, (int) Math.min(remainingNanos / 1_000_000L + 1, Integer.MAX_VALUE));
        } catch (IOException | RuntimeException e) {
            PassageFactory.closeQuietly(channel);
            throw e;
        } finally {
            state.registerAbort(null);
        }
        return PassageFactory.open(channel, tlsContext, target.getHostString(), target.getPort());
    }

    private List<InetSocketAddress> targets(final long deadline, final long[] resolvedBytes) throws IOException {
        final List<InetSocketAddress> targets = new ArrayList<>();
        if (!address.isUnresolved()) {
            targets.add(address);
            return targets;
        }
        if (!budgets.owner().tryReserve(Resource.RESOLVE_TASKS, 1)) {
            throw new IOException(new ResourceExhaustedException(Resource.RESOLVE_TASKS));
        }
        final CompletableFuture<InetAddress[]> resolved = new CompletableFuture<>();
        state.registerAbort(() -> resolved.completeExceptionally(new InterruptedIOException("연결 시도가 취소됐다")));
        try {
            executor.execute(() -> {
                InetAddress[] found = null;
                Throwable failure = null;
                try {
                    found = resolver.resolve(address.getHostString());
                } catch (Throwable t) {
                    failure = t;
                }

                budgets.owner().release(Resource.RESOLVE_TASKS, 1);
                if (failure != null) {
                    resolved.completeExceptionally(failure);
                } else {
                    resolved.complete(found);
                }
            });
        } catch (RuntimeException | Error e) {
            state.registerAbort(null);
            budgets.owner().release(Resource.RESOLVE_TASKS, 1);
            throw e;
        }
        final InetAddress[] addresses = await(resolved, deadline);
        long bytes = 0;
        for (final InetAddress each : addresses) {
            bytes += each.getAddress().length;
        }
        if (!preparationBytes.tryReserve(bytes)) {
            throw new ResourceExhaustedException(Resource.PREPARATION_BYTES);
        }
        resolvedBytes[0] = bytes;
        for (final InetAddress each : addresses) {
            targets.add(new InetSocketAddress(each, address.getPort()));
        }
        return targets;
    }

    @SuppressWarnings("THROWS_METHOD_THROWS_RUNTIMEEXCEPTION")
    @PolicyException(
            rule = "THROWS_METHOD_THROWS_RUNTIMEEXCEPTION",
            reason =
                    "Resolver failures preserve the original unchecked cause's type and identity, while checked causes become IO failures; wrapping the unchecked cause changes connection failure behavior.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private InetAddress[] await(final CompletableFuture<InetAddress[]> resolved, final long deadline)
            throws IOException {
        try {
            final long remaining = deadline - nanoClock.getAsLong();
            if (remaining <= 0) {
                throw new TimeoutException();
            }
            return resolved.get(remaining, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            throw new SocketTimeoutException("준비 기한 안에 연결하지 못했다");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("연결 시도가 중단됐다");
        } catch (ExecutionException e) {
            final Throwable cause = e.getCause();
            if (cause instanceof IOException) {
                throw (IOException) cause;
            }
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new IOException(cause);
        } finally {
            state.registerAbort(null);
        }
    }
}
