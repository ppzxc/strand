package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.WriteQueueLimit;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class LoopTimer {
    private final ConnectionLoop loop;
    private final EngineState state;
    private final ConnectionParams params;
    private final LoopClosing closing;
    private final Endpoint endpoint;
    private final Inbound inbound;
    private final @Nullable TlsPipe tls;
    private final long origin;
    private long lastElapsed;
    private Optional<ScheduledFuture<?>> timer = Optional.empty();
    private long timerAtNanos;
    private boolean reading = true;

    LoopTimer(
            final ConnectionLoop loop,
            final EngineState state,
            final ConnectionParams params,
            final LoopClosing closing,
            final Endpoint endpoint,
            final Inbound inbound,
            final @Nullable TlsPipe tls,
            final long origin) {
        this.loop = loop;
        this.state = state;
        this.params = params;
        this.closing = closing;
        this.endpoint = endpoint;
        this.inbound = inbound;
        this.tls = tls;
        this.origin = origin;
    }

    void advanceClock() {
        final long elapsed = Math.max(lastElapsed, params.nanoTime() - origin);
        lastElapsed = elapsed;
        endpoint.advanceTo(elapsed);
    }

    private boolean backlogged() {
        return endpoint.pendingOutputBytes()
                > WriteQueueLimit.of(
                        endpoint.peerMaxFrameSize(),
                        endpoint.peerMaxConcurrentStreams(),
                        endpoint.ownMaxConcurrentStreams(),
                        params.writeQueueBytes);
    }

    private long waitLimitNanos() {
        long limitNanos = Long.MAX_VALUE;
        final OptionalLong next = endpoint.nextDeadlineNanos();
        if (next.isPresent()) {
            limitNanos = next.getAsLong() - (params.nanoTime() - origin);
        }
        if (state.isPreparing()) {
            limitNanos = Math.min(limitNanos, params.prepareByNanos - params.nanoTime());
        }
        if (closing.isClosedSeen()) {
            limitNanos = Math.min(limitNanos, closing.getFinishDeadline() - params.nanoTime());
        }
        if (loop.isBlocked()) {
            limitNanos = Math.min(limitNanos, EngineState.WRITE_RETRY_NANOS);
        }
        return limitNanos;
    }

    private void onTimer() {
        timer = Optional.empty();
        loop.drive();
    }

    void cancelTimer() {
        if (timer.isPresent()) {
            timer.get().cancel(false);
            timer = Optional.empty();
        }
    }

    void updateRead() {
        final boolean want = !loop.isTransportGone()
                && !inbound.hasPendingInput()
                && (tls == null || tls.canAcceptRead())
                && !backlogged();
        if (want != reading) {
            reading = want;
            state.currentChannel().config().setAutoRead(want);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void scheduleTimer() {
        final long limit = waitLimitNanos();
        if (limit == Long.MAX_VALUE) {
            cancelTimer();
        } else {
            final long delayNanos = limit <= 0 ? 0 : limit;
            final long timerDeadline = params.nanoTime() + delayNanos;
            final Optional<ScheduledFuture<?>> current = timer;
            if (!current.isPresent() || current.get().isDone() || timerAtNanos - timerDeadline > 0) {
                cancelTimer();
                timerAtNanos = timerDeadline;
                try {
                    timer = Optional.of(params.eventLoop()
                            .schedule(
                                    this::onTimer,
                                    delayNanos / EngineState.NANOS_PER_MILLI + 1,
                                    TimeUnit.MILLISECONDS));
                } catch (RuntimeException e) {
                    timer = Optional.empty();
                }
            }
        }
    }
}
