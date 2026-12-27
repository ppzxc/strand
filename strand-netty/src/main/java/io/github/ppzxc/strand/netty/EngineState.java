package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.PreparationState;
import io.github.ppzxc.strand.netty.internal.ProgressSlots;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.channel.EventLoop;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class EngineState {
    static final CollectionSpace UNLIMITED_SPACE = CollectionSpace.of(Integer.MAX_VALUE, Integer.MAX_VALUE);
    static final int MAX_STEP_UNITS = 64;
    static final int READ_CHUNK_BYTES = 16 * 1024;
    static final long WRITE_RETRY_NANOS = 1_000_000L;
    static final long NOTICE_SLOTS = 1;
    static final long NANOS_PER_MILLI = 1_000_000L;

    private final AtomicReference<StrandChannel> channel;
    private final EventLoop eventLoop;
    private final CollectionSpace collectionSpace;
    private final PreparationState preparationState = new PreparationState();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final AtomicReference<@Nullable ScheduledFuture<?>> preparationTimer = new AtomicReference<>();
    private @Nullable ConnectionLoop active;
    private PreparationStage stage = PreparationStage.CONNECTION;

    EngineState(final ConnectionParams params, final StrandChannel channel) {
        this.channel = new AtomicReference<>(channel);
        this.eventLoop = params.eventLoop();
        this.collectionSpace = CollectionSpace.of(
                ProgressSlots.eventSlots(
                        params.budgets().usage(Resource.RESULT_EVENT_BYTES).limit(), params.maxFrameSize),
                ProgressSlots.outputSlots(
                        params.budgets().usage(Resource.CONTROL_OUTPUT_BYTES).limit()));
    }

    boolean isStopped() {
        return stopped.get();
    }

    void markStopped() {
        stopped.set(true);
        cancelPreparationTimer();
    }

    void holdPreparationTimer(final ScheduledFuture<?> timer) {
        preparationTimer.set(timer);
        if (isStopped()) {
            runOnLoop(this::cancelPreparationTimer);
        }
    }

    private void cancelPreparationTimer() {
        final ScheduledFuture<?> timer = preparationTimer.getAndSet(null);
        if (timer != null && eventLoop.inEventLoop()) {
            timer.cancel(false);
        }
    }

    @Nullable
    ConnectionLoop activeLoop() {
        return active;
    }

    void setActive(final ConnectionLoop loop) {
        active = loop;
    }

    PreparationState getPreparationState() {
        return preparationState;
    }

    boolean isPreparing() {
        return preparationState.isPreparing();
    }

    PreparationStage getStage() {
        return stage;
    }

    boolean isAtStage(final PreparationStage expected) {
        return stage == expected;
    }

    void setStage(final PreparationStage value) {
        stage = value;
    }

    CollectionSpace getCollectionSpace() {
        return collectionSpace;
    }

    @Nullable
    StrandChannel getChannel() {
        return channel.get();
    }

    StrandChannel currentChannel() {
        return Objects.requireNonNull(channel.get());
    }

    void replaceChannel(final StrandChannel next) {
        channel.set(next);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void runOnLoop(final Runnable task) {
        final AtomicBoolean started = new AtomicBoolean();
        final Runnable once = () -> {
            if (started.compareAndSet(false, true)) {
                task.run();
            }
        };
        try {
            eventLoop.execute(once);
        } catch (RuntimeException | Error e) {
            once.run();
        }
    }
}
