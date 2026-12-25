package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class LoopClosing {
    private final ConnectionLoop loop;
    private final EngineState state;
    private final ConnectionParams params;
    private final ConnectionPreparation preparing;
    private final ConnectionTeardown teardown;
    private final Endpoint endpoint;
    private final Outbound outbound;
    private final @Nullable TlsPipe tls;
    private boolean closedSeen;
    private boolean outputShutdown;
    private boolean closeStarted;
    private long finishDeadline;
    private @Nullable Throwable ioFailure;
    private @Nullable Throwable endCause;
    private @Nullable CloseReason closeReason;

    LoopClosing(
            final ConnectionLoop loop,
            final EngineState state,
            final ConnectionParams params,
            final ConnectionPreparation preparing,
            final ConnectionTeardown teardown,
            final Endpoint endpoint,
            final Outbound outbound,
            final @Nullable TlsPipe tls) {
        this.loop = loop;
        this.state = state;
        this.params = params;
        this.preparing = preparing;
        this.teardown = teardown;
        this.endpoint = endpoint;
        this.outbound = outbound;
        this.tls = tls;
    }

    boolean isClosedSeen() {
        return closedSeen;
    }

    long getFinishDeadline() {
        return finishDeadline;
    }

    void setEndCause(final Throwable cause) {
        endCause = cause;
    }

    void setIoFailure(final Throwable cause) {
        ioFailure = cause;
    }

    void recordIoFailure(final Throwable cause) {
        if (ioFailure == null) {
            ioFailure = cause;
        }
    }

    void onClosed(final Event event) {
        final CloseReason reason = event.closeReason().get();
        final Throwable cause = ioFailure != null ? ioFailure : endCause;
        final CloseNotice notice = notice(reason, cause);
        teardown.setFinalNotice(notice);
        finishDeadline = Saturating.add(params.nanoTime(), params.closeFinishNanos);
        closedSeen = true;
        closeReason = reason;
        if (state.isPreparing()) {
            final Throwable ended = cause != null ? cause : new ConnectionEndedException(notice);
            if (isAuthenticationEnd(reason)) {
                preparing.failPreparation(PreparationStage.AUTHENTICATION, ended);
            } else {
                preparing.failPreparation(state.getStage(), ended);
            }
        }
        if (loop.isTransportGone() || reason.kind() == CloseReason.Kind.DISCONNECTED) {
            loop.setFinished(true);
        }
    }

    private boolean isAuthenticationEnd(final CloseReason reason) {
        return reason.errorCode() == ErrorCode.UNAUTHENTICATED
                || (params.role() == ConnectionParams.Role.CLIENT
                        && reason.errorCode() == ErrorCode.INTERNAL_ERROR
                        && peerSent(reason));
    }

    private static boolean peerSent(final CloseReason reason) {
        return reason.sender().equals(Optional.of(CloseReason.Sender.PEER));
    }

    private static CloseNotice.Sender sender(final CloseReason reason) {
        return peerSent(reason) ? CloseNotice.Sender.PEER : CloseNotice.Sender.LOCAL;
    }

    private static CloseNotice notice(final CloseReason reason, final @Nullable Throwable cause) {
        final CloseNotice selected;
        switch (reason.kind()) {
            case CLOSE:
                selected = CloseNotice.close(sender(reason));
                break;
            case ERROR_CLOSE:
                selected = CloseNotice.errorClose(reason.errorCode(), sender(reason), cause);
                break;
            default:
                selected = CloseNotice.disconnected(cause);
                break;
        }
        return reason.reason().map(selected::withReason).orElse(selected);
    }

    void finishClosing() throws IOException {
        if (closedSeen && !loop.isFinished()) {
            closeOutput(params.nanoTime() - finishDeadline >= 0);
        }
    }

    private void closeOutput(final boolean expired) throws IOException {
        if (expired) {
            loop.setFinished(true);
        } else if (!outputShutdown && !outbound.writingNow() && endpoint.nextOutput() == null) {
            finishOutput();
        }
    }

    private void finishOutput() throws IOException {
        if (outbound.finishClose(Objects.requireNonNull(closeReason))) {
            if (tlsReady()) {
                outputShutdown = true;
                state.currentChannel().shutdownOutputNow();
            }
        } else {
            loop.setBlocked(true);
        }
    }

    private boolean tlsReady() {
        boolean ready = tls == null;
        if (tls != null && tls.pendingOutput()) {
            ready = false;
        } else if (tls != null && !closeStarted) {
            closeStarted = true;
            tls.shutdownOutput();
            final boolean pending = tls.pendingOutput();
            loop.setBlocked(pending);
            ready = !pending;
        } else if (tls != null) {
            ready = true;
        }
        return ready;
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void abort(final Throwable original) {
        endCause = original;
        try {
            endpoint.disconnect();
            loop.collectEvents();
        } catch (RuntimeException | Error e) {
            try {
                original.addSuppressed(e);
            } catch (IllegalArgumentException ignored) {
                IgnoredFailure.acknowledge();
            }
        }
        loop.setFinished(true);
    }
}
