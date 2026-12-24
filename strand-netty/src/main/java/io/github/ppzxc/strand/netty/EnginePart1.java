package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.buffer.ByteBuf;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EnginePart1 extends EngineState {
    EnginePart1(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    ResourceUsage usage(final Resource resource) {
        return connectionParams.budgets().usage(resource);
    }

    void onRead(final ByteBuf buffer) {
        final ConnectionEngine.EngineLoop current = active;
        if (current == null || stopped.get()) {
            return;
        }
        final byte[] bytes = new byte[buffer.readableBytes()];
        buffer.readBytes(bytes);
        current.accept(bytes);
    }

    boolean attemptEnded() {
        return connectFailure != null || tornDown.get();
    }
}
