package io.github.ppzxc.strand.netty;

import io.netty.util.concurrent.Promise;
import java.net.InetSocketAddress;
import org.jspecify.annotations.Nullable;

class ConnectionAttempt extends ConnectionSignals {
    @Nullable
    ConnectAttemptState attempt;

    @Nullable
    PreparationBytes preparationBytes;

    @Nullable
    InetSocketAddress localAddress;

    @Nullable
    UnreleasedHandlers unreleased;

    private HandlerFailureNotice handlerFailure = new HandlerFailureNotice(null);

    ConnectionAttempt(final Object... supplied) {
        super(supplied);
    }

    final void setAttempt(final ConnectAttemptState state) {
        attempt = state;
    }

    final void configureClientAttempt(
            final ConnectAttemptState state,
            final Promise<@Nullable Void> completion,
            final PreparationBytes bytes,
            final @Nullable InetSocketAddress bindAddress,
            final HostResolver hostResolver,
            final ConnectionParams.ChannelSource channelSource,
            final Transport selectedTransport,
            final HandlerFailureNotice failures) {
        setAttempt(state);
        this.released = completion;
        this.preparationBytes = bytes;
        this.localAddress = bindAddress;
        this.resolver = hostResolver;
        this.channels = channelSource;
        this.transport = selectedTransport;
        this.handlerFailure = failures;
    }

    final void configureServer(
            final @Nullable UnreleasedHandlers handlers,
            final Transport selectedTransport,
            final HandlerFailureNotice failures) {
        this.unreleased = handlers;
        this.transport = selectedTransport;
        this.handlerFailure = failures;
    }

    final void handlerFailed(final IncomingRequest request, final Throwable failure) {
        handlerFailure.deliver(request, failure);
    }

    final void bindAttempt(final ConnectionEngine engine) {
        if (attempt != null) {
            attempt.bind(engine);
        }
    }

    final void cancelAttempt() {
        if (attempt != null) {
            attempt.cancel();
        }
    }

    final boolean confirmAttempt() {
        return attempt == null || attempt.confirm();
    }

    final boolean hasPreparationBytes() {
        return preparationBytes != null;
    }

    final boolean tryReservePreparationBytes(final long bytes) {
        return preparationBytes == null || preparationBytes.tryReserve(bytes);
    }

    final void releasePreparationBytes(final long bytes) {
        if (preparationBytes != null) {
            preparationBytes.release(bytes);
        }
    }

    final void releaseAllPreparationBytes() {
        if (preparationBytes != null) {
            preparationBytes.releaseAll();
        }
    }
}
