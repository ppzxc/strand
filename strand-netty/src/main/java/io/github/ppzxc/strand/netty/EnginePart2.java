package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
class EnginePart2 extends EngineHold {
    EnginePart2(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void dispose(final PreparedHandler handler) {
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

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void notifyFailed(final PreparationFailure failure) {
        try {
            connectionParams.executeApplication(() -> connectionParams.notifyFailed(failure));
        } catch (RuntimeException | Error e) {
            try {
                failure.cause().addSuppressed(e);
            } catch (IllegalArgumentException ignored) {
                // addSuppressed rejects only when the suppressed exception is the cause itself.
            }
            connectionParams.notifyRejected(failure);
        }
    }

    static long earlyCost(final Event event) {
        return (long) event.body().length + event.extensions().length + REQUEST_OVERHEAD;
    }

    static Resource[] progressKinds() {
        return new Resource[] {
            Resource.FRAME_ASSEMBLY_BYTES,
            Resource.CONTROL_OUTPUT_BYTES,
            Resource.RESULT_EVENT_BYTES,
            Resource.TLS_PLAINTEXT_BYTES,
            Resource.TLS_CIPHERTEXT_BYTES,
            Resource.TLS_CONTROL_BYTES
        };
    }

    static Throwable copyFailure(final Throwable failure) {
        final Throwable copy = new Throwable(failure.getClass().getName());
        copy.setStackTrace(failure.getStackTrace());
        return copy;
    }

    void releaseResolvedBytes() {
        if (resolvedBytes > 0) {
            connectionParams.releasePreparationBytes(resolvedBytes);
            resolvedBytes = 0;
        }
    }

    static Certainty map(final io.github.ppzxc.strand.core.internal.Certainty certainty) {
        final Certainty selected;
        switch (certainty) {
            case RESPONSE:
                selected = Certainty.RESPONSE;
                break;
            case NOT_PROCESSED:
                selected = Certainty.NOT_PROCESSED;
                break;
            default:
                selected = Certainty.UNKNOWN;
                break;
        }
        return selected;
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void runOnLoop(final Runnable task) {
        try {
            loop.execute(task);
        } catch (RuntimeException e) {
            task.run();
        }
    }

    Result<CloseNotice> closed() {
        return closeCompletion;
    }
}
