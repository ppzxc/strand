package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.netty.internal.StrandServerChannel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.Promise;
import java.net.SocketAddress;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Accepts connections on a bound Netty server socket.
@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "The listener adapts the netty.internal server channel for the public bind API.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public final class Listener {
    private final StrandServerChannel channel;
    private final EventLoop loop;
    private final AtomicReference<@Nullable SocketAddress> boundAddress = new AtomicReference<>();
    private final AtomicBoolean settled = new AtomicBoolean();
    private final Promise<@Nullable Void> closeResult;
    private static final long RELEASE_POLL_NS = 1_000_000L;

    private final CompletableFuture<@Nullable Void> terminationResult = new CompletableFuture<>();

    Listener(final StrandServerChannel channel, final EventLoop loop) {
        this.channel = channel;
        this.loop = loop;
        this.closeResult = loop.newPromise();
        closeResult.setUncancellable();
        channel.pipeline().addLast(new ChannelInboundHandlerAdapter() {
            @Override
            public void channelUnregistered(final ChannelHandlerContext ctx) throws Exception {
                super.channelUnregistered(ctx);
                ctx.executor().execute(() -> settleWhenReleased(loop));
            }
        });
    }

    void bound() {
        boundAddress.set(channel.localAddress());
    }

    /// Returns the address to which this listener is bound.
    public SocketAddress localAddress() {
        return Objects.requireNonNull(boundAddress.get(), "바인딩하기 전에는 앱에 보이지 않는다");
    }

    /// Closes the listening socket.
    @SuppressWarnings("FutureReturnValueIgnored")
    @PolicyException(
            rule = "FutureReturnValueIgnored",
            reason =
                    "The channel close callback settles the public closed and terminated views; close() only initiates release.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void close() {
        if (channel.isRegistered()) {
            channel.close();
        } else {
            channel.unsafe().closeForcibly();
            settle();
        }
    }

    /// Returns a future that completes when the listening socket is closed and
    /// released.
    public Future<@Nullable Void> closed() {
        return closedView(loop.newPromise());
    }

    private Future<@Nullable Void> closedView(final Promise<@Nullable Void> view) {
        view.setUncancellable();
        if (closeResult.isDone()) {
            copyCompletion(view, closeResult);
        } else {
            closeResult.addListener(future -> copyCompletion(view, future));
        }
        return view;
    }

    private static void copyCompletion(
            final Promise<@Nullable Void> view, final Future<? super @Nullable Void> source) {
        if (source.isSuccess()) {
            view.trySuccess(null);
        } else {
            view.tryFailure(source.cause());
        }
    }

    CompletableFuture<@Nullable Void> terminated() {
        return terminationResult;
    }

    @SuppressWarnings({"EmptyCatch", "PMD.EmptyCatchBlock"})
    @PolicyException(
            rule = "EmptyCatch",
            reason =
                    "A rejected release poll means the event loop is shutting down; the listener settles immediately afterward.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.EmptyCatchBlock",
            reason =
                    "A rejected release poll means the event loop is shutting down; the listener settles immediately afterward.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void settleWhenReleased(final EventLoop loop) {
        if (channel.socketHeld() && !loop.isShuttingDown()) {
            try {
                loop.schedule(() -> settleWhenReleased(loop), RELEASE_POLL_NS, TimeUnit.NANOSECONDS)
                        .addListener(timer -> {
                            if (timer.isCancelled()) {
                                settle();
                            }
                        });
                return;
            } catch (RejectedExecutionException e) {
            }
        }
        settle();
    }

    private void settle() {
        if (settled.compareAndSet(false, true)) {
            terminationResult.complete(null);
            closeResult.trySuccess(null);
        }
    }
}
