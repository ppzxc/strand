package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.PreparationState;
import java.util.ArrayDeque;
import java.util.Queue;
import org.jspecify.annotations.Nullable;

final class EarlyRequests {
    private final ConnectionParams params;
    private final PreparationState preparation;
    private final Queue<EarlyRequest> held = new ArrayDeque<>();

    private @Nullable Endpoint endpoint;

    EarlyRequests(final ConnectionParams params, final PreparationState preparation) {
        this.params = params;
        this.preparation = preparation;
    }

    void attach(final Endpoint loopEndpoint) {
        endpoint = loopEndpoint;
    }

    boolean hold(final Event event, final long receivedAtNanos) {
        final EarlyRequest early = new EarlyRequest(event, receivedAtNanos);
        final boolean reserved = preparation.isPreparing()
                && params.budgets().tryReserve(Resource.PREPARATION_BYTES, early.preparationBytes());
        if (reserved) {
            held.add(early);
        }
        return reserved;
    }

    void drop(final boolean refuse) {
        final Endpoint current = endpoint;
        for (EarlyRequest early = held.poll(); early != null; early = held.poll()) {
            if (refuse && current != null) {
                current.refuseRequest(early.streamId());
            }
            params.budgets().release(Resource.PREPARATION_BYTES, early.preparationBytes());
        }
    }

    @Nullable
    EarlyRequest next() {
        final EarlyRequest early = held.poll();
        if (early != null) {
            params.budgets().release(Resource.PREPARATION_BYTES, early.preparationBytes());
        }
        return early;
    }

    boolean forget(final Event event) {
        return held.removeIf(early -> {
            final boolean same = early.streamId() == event.streamId();
            if (same) {
                params.budgets().release(Resource.PREPARATION_BYTES, early.preparationBytes());
            }
            return same;
        });
    }
}
