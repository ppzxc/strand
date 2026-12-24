package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.netty.internal.StrandChannel;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EngineRequest extends EnginePart2 {
    EngineRequest(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    void abort() {
        commands.abort();
    }

    void shutdownAbort() {
        connectionParams.cancelAttempt();
        abort();
    }
}
