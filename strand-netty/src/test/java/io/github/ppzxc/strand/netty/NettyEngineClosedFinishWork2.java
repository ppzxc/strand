package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NettyEngineClosedFinishWork2 extends NettyEngineClosedFinishWork {
    @AfterEach
    void tearDown() throws IOException {
        if (rig != null) {
            rig.close();
        }
    }

    static NettyEngineRig.Tuning tuning() {
        return new NettyEngineRig.Tuning()
                .config(config -> config.ackTimeoutMs(ACK_TIMEOUT_MS).idleIntervalMs(IDLE_INTERVAL_MS));
    }

    CloseNotice ended() throws InterruptedException, ExecutionException, TimeoutException {
        return Objects.requireNonNull(rig).closeNotice();
    }

    void closeAndAwaitClosed() throws InterruptedException, ExecutionException, TimeoutException {
        Objects.requireNonNull(rig).closeConnection();
        Objects.requireNonNull(rig).awaitPeerEnded();
    }
}
