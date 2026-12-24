package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

final class NettyEngineConnectionEndSupport {

    static final byte[] BODY = new byte[20];

    static final long FINISH_MS = 100;

    private NettyEngineConnectionEndSupport() {}

    static NettyEngineRig client() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return NettyEngineRig.client(new NettyEngineRig.Tuning().closeFinish(Duration.ofMillis(FINISH_MS)));
    }

    static RequestHandle send(final NettyEngineRig rig) {
        return rig.local().request(Request.of(NettyEngineRig.TYPE, BODY));
    }

    static CloseNotice notice(final NettyEngineRig rig)
            throws InterruptedException, ExecutionException, TimeoutException {
        return rig.local().closeNotice();
    }

    static RequestResult result(final NettyEngineRig rig, final RequestHandle handle)
            throws InterruptedException, ExecutionException, TimeoutException {
        return rig.local().result(handle.result());
    }

    static RequestHandle sendAndAwaitPeer(final NettyEngineRig rig) throws InterruptedException {
        final RequestHandle handle = send(rig);
        rig.peer().awaitRequests(1);
        return handle;
    }
}
