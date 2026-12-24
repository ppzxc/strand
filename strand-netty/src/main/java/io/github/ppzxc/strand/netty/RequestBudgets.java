package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

final class RequestBudgets {
    private final ConnectionParams params;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    private final Map<Long, HeldBytes> heldBytes = new HashMap<>();

    RequestBudgets(final ConnectionParams params) {
        this.params = params;
    }

    @Nullable
    Resource reserveOutgoing(final long bytes) {
        final Resource exhausted;
        if (params.budgets().tryReserve(Resource.OUTGOING_REQUESTS, 1)) {
            if (params.budgets().tryReserve(Resource.OUTGOING_BYTES, bytes)) {
                exhausted = null;
            } else {
                params.budgets().release(Resource.OUTGOING_REQUESTS, 1);
                exhausted = Resource.OUTGOING_BYTES;
            }
        } else {
            exhausted = Resource.OUTGOING_REQUESTS;
        }
        return exhausted;
    }

    void releaseOutgoing(final long bytes) {
        params.budgets().release(Resource.OUTGOING_BYTES, bytes);
        params.budgets().release(Resource.OUTGOING_REQUESTS, 1);
    }

    boolean reserveIncoming(final long bytes) {
        boolean reserved = params.budgets().tryReserve(Resource.INCOMING_REQUESTS, 1);
        if (reserved && !params.budgets().tryReserve(Resource.INCOMING_BYTES, bytes)) {
            params.budgets().release(Resource.INCOMING_REQUESTS, 1);
            reserved = false;
        }
        if (reserved && !params.budgets().tryReserve(Resource.HANDLER_TASKS, 1)) {
            params.budgets().release(Resource.INCOMING_BYTES, bytes);
            params.budgets().release(Resource.INCOMING_REQUESTS, 1);
            reserved = false;
        }
        return reserved;
    }

    void holdOutgoing(final long streamId, final long bytes) {
        params.budgets().release(Resource.OUTGOING_REQUESTS, 1);
        holdBytes(streamId, Resource.OUTGOING_BYTES, bytes);
    }

    void returnIncoming(final IncomingState state) {
        if (state.claimCountReturn()) {
            params.budgets().release(Resource.INCOMING_REQUESTS, 1);
        }
        returnIncomingBytes(state);
    }

    void returnIncomingBytes(final IncomingState state) {
        if (state.claimBytesReturn()) {
            params.budgets().release(Resource.INCOMING_BYTES, state.reservedBytes);
        }
    }

    void holdBytes(final long streamId, final Resource resource, final long amount) {
        if (amount > 0) {
            heldBytes.put(streamId, new HeldBytes(resource, amount));
        }
    }

    void returnHeldBytes(final long streamId) {
        final HeldBytes held = heldBytes.remove(streamId);
        if (held != null) {
            params.budgets().release(held.resource, held.amount);
        }
    }

    void returnAllHeldBytes() {
        for (final HeldBytes held : heldBytes.values()) {
            params.budgets().release(held.resource, held.amount);
        }
        heldBytes.clear();
    }

    private static final class HeldBytes {
        private final Resource resource;
        private final long amount;

        HeldBytes(final Resource resource, final long amount) {
            this.resource = resource;
            this.amount = amount;
        }
    }
}
