package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.util.ArrayList;
import java.util.logging.Level;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EngineRequest extends EnginePart3 {
    EngineRequest(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    void abort() {
        commands.abort();
    }

    void releaseSlots() {
        dropEarlyRequests(false);
        requestBudgets.returnAllHeldBytes();
        connectionParams.releaseAllPreparationBytes();
        ConnectionAdmission.releaseProgress(
                connectionParams.budgets(), connectionParams.space, ConnectionAdmission.progressKinds().length);
        connectionParams.budgets().releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
        releasePreparingSlot();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    static void diagnoseHandlerFailure(final IncomingRequest request, final Throwable failure) {
        if (ConnectionEngine.LOGGER.isLoggable(Level.WARNING)) {
            try {
                ConnectionEngine.LOGGER.log(
                        Level.WARNING, "받은 요청 핸들러가 예외를 던졌다(type=" + request.type() + ")", sanitizedFailure(failure));
            } catch (RuntimeException ignored) {
                IgnoredFailure.acknowledge();
            }
        }
    }

    void failLeftovers() {
        outgoing.failAll();
        new ArrayList<>(incoming.values())
                .forEach(request -> finishIncoming(request.state(), RequestEnd.connectionEnd()));
    }

    void onRequestReset(final Event event) {
        if (earlyRequests.removeIf(early -> {
            final boolean same = early.streamId() == event.streamId();
            if (same) {
                connectionParams.budgets().release(Resource.PREPARATION_BYTES, earlyCost(early));
            }
            return same;
        })) {
            return;
        }
        final IncomingRequest request = incoming.get(event.streamId());
        if (request != null) {
            finishIncoming(
                    request.state(), RequestEnd.peerReset(event.resetErrorCode().getAsLong()));
        }
    }

    void shutdownAbort() {
        connectionParams.cancelAttempt();
        abort();
    }
}
