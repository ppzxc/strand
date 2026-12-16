package io.github.ppzxc.strand.netty;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

class NettyEngineRigWork7 extends NettyEngineRigWork6 {
    NettyEngineRigWork7(
            final ConnectionParams.Role role,
            final @Nullable RequestHandler handler,
            final NettyEngineRig.Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        super(role, handler, tuning);
    }

    void step() throws InterruptedException, ExecutionException, TimeoutException {
        inject(new byte[0]);
    }

    void peerClose(final int code) throws InterruptedException, ExecutionException, TimeoutException {
        inject(requirePeer().runDetached(endpoint -> endpoint.close(code)));
    }
}
