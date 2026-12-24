package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.netty.internal.StrandChannel;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EngineDispatch extends EnginePipes {
    EngineDispatch(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    void close() {
        commands.close();
    }

    void expireCredential() {
        commands.expireCredential();
    }

    void revokeCredential() {
        commands.revokeCredential();
    }

    void closeExcessiveUse() {
        commands.closeExcessiveUse();
    }

    void cancelAttempt() {
        runOnLoop(() -> {
            if (!preparation.isPreparing()) {
                return;
            }
            if (active == null) {
                setupFailed(new ConnectionAttemptCancelledException());
            } else {
                commands.submit(new CancelAttemptCommand());
            }
        });
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        return outgoing.request(request, options);
    }

    private static final class CancelAttemptCommand implements LoopCommand {
        @Override
        public void execute(final ConnectionEngine.EngineLoop loop) {
            loop.cancelAttempt();
        }

        @Override
        public void abandon() {}
    }
}
