package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This slice crosses into netty.internal StrandChannel.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class EngineHold extends EnginePart1 {
    EngineHold(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    void holdBytes(final long streamId, final Resource resource, final long amount) {
        if (amount > 0) {
            heldBytes.put(streamId, new HeldBytes(resource, amount));
        }
    }

    void returnHeldBytes(final long streamId) {
        final HeldBytes held = heldBytes.remove(streamId);
        if (held != null) {
            connectionParams.budgets().release(held.resource, held.amount);
        }
    }

    void returnAllHeldBytes() {
        for (final HeldBytes held : heldBytes.values()) {
            connectionParams.budgets().release(held.resource, held.amount);
        }
        heldBytes.clear();
    }

    void completeReleased() {
        if (releasedNotified) {
            return;
        }
        releasedNotified = connectionParams.completeReleased();
    }

    @Nullable
    Resource reserveOutgoing(final long bytes) {
        final Resource exhausted;
        if (connectionParams.budgets().tryReserve(Resource.OUTGOING_REQUESTS, 1)) {
            if (connectionParams.budgets().tryReserve(Resource.OUTGOING_BYTES, bytes)) {
                exhausted = null;
            } else {
                connectionParams.budgets().release(Resource.OUTGOING_REQUESTS, 1);
                exhausted = Resource.OUTGOING_BYTES;
            }
        } else {
            exhausted = Resource.OUTGOING_REQUESTS;
        }
        return exhausted;
    }

    void releaseOutgoing(final long bytes) {
        connectionParams.budgets().release(Resource.OUTGOING_BYTES, bytes);
        connectionParams.budgets().release(Resource.OUTGOING_REQUESTS, 1);
    }

    boolean attemptEnded() {
        return connectFailure != null || tornDown.get();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Every failure while publishing readiness must abandon a client attempt and reject preparation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void notifyReady(final ConnectionEngine.EngineLoop loop) {
        try {
            connectionParams.executeApplication(() -> connectionParams.notifyReady(facade));
        } catch (RuntimeException | Error e) {
            if (connectionParams.role() == ConnectionParams.Role.CLIENT) {
                loop.abandon();
                connectionParams.notifyRejected(new PreparationFailure(connectionParams.peerAddress(), stage, e));
            }
        }
    }

    boolean reserveIncoming(final long bytes) {
        boolean reserved = connectionParams.budgets().tryReserve(Resource.INCOMING_REQUESTS, 1);
        if (reserved && !connectionParams.budgets().tryReserve(Resource.INCOMING_BYTES, bytes)) {
            connectionParams.budgets().release(Resource.INCOMING_REQUESTS, 1);
            reserved = false;
        }
        if (reserved && !connectionParams.budgets().tryReserve(Resource.HANDLER_TASKS, 1)) {
            connectionParams.budgets().release(Resource.INCOMING_BYTES, bytes);
            connectionParams.budgets().release(Resource.INCOMING_REQUESTS, 1);
            reserved = false;
        }
        return reserved;
    }

    static final class HeldBytes {
        final Resource resource;
        final long amount;

        HeldBytes(final Resource resource, final long amount) {
            this.resource = resource;
            this.amount = amount;
        }
    }
}
