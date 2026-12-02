package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This slice crosses into netty.internal StrandChannel.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class EnginePart2 extends EngineHold {
    EnginePart2(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Executor rejection must still track the handler so its factory slot can be released later.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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

    @SuppressWarnings({"EmptyCatch", "PMD.EmptyCatchBlock", "PMD.AvoidCatchingGenericException"})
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
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Every failure while delivering a preparation failure must still reject the attempt with that failure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void notifyFailed(final PreparationFailure failure) {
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
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A rejected event-loop task must still run on the caller so connection setup cannot stall.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
