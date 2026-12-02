package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.CloseNotice;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class EngineClosedFinishFixture {
    static final long LIMIT_MS = 5000;
    static final long ACK_TIMEOUT_MS = 1000;
    static final long IDLE_INTERVAL_MS = 3000;
    static final long UNRESPONSIVE_CODE = 6;
    static final long PLENTY = 1_000_000;

    @Nullable
    EngineRig rig;

    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    static EngineRigTuning tuning() {
        return new EngineRigTuning()
                .config(config -> config.ackTimeoutMs(ACK_TIMEOUT_MS).idleIntervalMs(IDLE_INTERVAL_MS));
    }

    void tick(final long millis) {
        rig.controls().clockControl().advance(Duration.ofMillis(millis));
        rig.controls().driver().settle();
    }

    boolean alive() {
        return !rig.controls().connectionControl().isClosed();
    }

    CloseNotice ended() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return rig.controls().connectionControl().closeNotice();
    }
}
