package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

final class NettyEngineClosedFinishSupport {

    static final long LIMIT_MS = 5000;

    static final long ACK_TIMEOUT_MS = 1000;

    static final long IDLE_INTERVAL_MS = 3000;

    static final long UNRESPONSIVE_CODE = 6;

    static final long PLENTY = 1_000_000;

    private NettyEngineClosedFinishSupport() {}

    static NettyEngineRig.Tuning tuning() {
        return new NettyEngineRig.Tuning()
                .config(config -> config.ackTimeoutMs(ACK_TIMEOUT_MS).idleIntervalMs(IDLE_INTERVAL_MS));
    }

    static CloseNotice ended(final NettyEngineRig rig)
            throws InterruptedException, ExecutionException, TimeoutException {
        return rig.local().closeNotice();
    }

    static void closeAndAwaitClosed(final NettyEngineRig rig)
            throws InterruptedException, ExecutionException, TimeoutException {
        rig.local().closeConnection();
        rig.peer().awaitEnded();
    }
}
