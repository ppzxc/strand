package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EnginePart3 extends EnginePart2 {
    EnginePart3(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    void returnIncoming(final IncomingState state) {
        if (state.claimCountReturn()) {
            connectionParams.budgets().release(Resource.INCOMING_REQUESTS, 1);
        }
        returnIncomingBytes(state);
    }

    boolean holdEarlyRequest(final Event event) {
        if (!preparation.isPreparing()
                || !connectionParams.budgets().tryReserve(Resource.PREPARATION_BYTES, earlyCost(event))) {
            return false;
        }
        earlyRequests.add(event);
        return true;
    }

    void dropEarlyRequests(final boolean refuse) {
        final Endpoint endpoint = loopEndpoint;
        for (Event early = earlyRequests.poll(); early != null; early = earlyRequests.poll()) {
            if (refuse && endpoint != null) {
                endpoint.refuseRequest(early.streamId());
            }
            connectionParams.budgets().release(Resource.PREPARATION_BYTES, earlyCost(early));
        }
    }

    static Throwable sanitizedFailure(final Throwable failure) {
        final Throwable copy = copyFailure(failure);
        final Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(failure);
        Throwable tail = copy;
        for (Throwable cause = failure.getCause(); cause != null && !seen.contains(cause); cause = cause.getCause()) {
            seen.add(cause);
            final Throwable causeCopy = copyFailure(cause);
            tail.initCause(causeCopy);
            tail = causeCopy;
        }
        return copy;
    }

    void finishIncoming(final IncomingState state, final RequestEnd end) {
        incoming.remove(state.streamId);
        returnIncoming(state);
        state.finish(end);
    }

    void failPreparation(final PreparationStage failedStage, final Throwable cause) {
        if (preparation.finish()) {
            dropEarlyRequests(true);
            confirmAttempt();
            releasePreparingSlot();
            final PreparationFailure failure =
                    new PreparationFailure(connectionParams.peerAddress(), failedStage, cause);
            notifyFailed(failure);
        }
    }
}
