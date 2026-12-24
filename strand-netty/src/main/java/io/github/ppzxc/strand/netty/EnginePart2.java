package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.netty.internal.StrandChannel;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EnginePart2 extends EnginePart1 {
    EnginePart2(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    void releaseResolvedBytes() {
        if (resolvedBytes > 0) {
            connectionParams.releasePreparationBytes(resolvedBytes);
            resolvedBytes = 0;
        }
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
