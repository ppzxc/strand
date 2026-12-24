package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.netty.internal.StrandChannel;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EngineRequest extends EnginePart2 {
    EngineRequest(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    void abort() {
        commands.abort();
    }

    void releaseSlots() {
        early.drop(false);
        requestBudgets.returnAllHeldBytes();
        connectionParams.releaseAllPreparationBytes();
        ConnectionAdmission.releaseProgress(
                connectionParams.budgets(), connectionParams.space, ConnectionAdmission.progressKinds().length);
        connectionParams.budgets().releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
        preparing.releasePreparingSlot();
    }

    void failLeftovers() {
        outgoing.failAll();
        incoming.endAll();
    }

    void shutdownAbort() {
        connectionParams.cancelAttempt();
        abort();
    }
}
