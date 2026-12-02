package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyEngineBlockedWriteWork2 extends NettyEngineBlockedWriteWork {
    static final long ACK_TIMEOUT_MS = 1000;
    static final long IDLE_INTERVAL_MS = 3000;
    static final long FINISH_MS = 100;
    static final long UNRESPONSIVE_CODE = 6;
    static final long PLENTY = 1_000_000;
    static final byte[] BODY = new byte[50];

    static NettyEngineRig.Tuning tuning() {
        return new NettyEngineRig.Tuning()
                .config(config -> config.ackTimeoutMs(ACK_TIMEOUT_MS).idleIntervalMs(IDLE_INTERVAL_MS))
                .closeFinish(Duration.ofMillis(FINISH_MS));
    }

    static RequestHandle send(final NettyStrandConnection connection) {
        return connection.request(Request.of(NettyEngineRig.TYPE, BODY));
    }

    static CloseNotice unresponsiveNoticeAfterTheAckWait(final NettyEngineRig rig)
            throws InterruptedException, ExecutionException, TimeoutException {
        final NettyStrandConnection connection = rig.testConnection();
        rig.tick(IDLE_INTERVAL_MS);
        rig.tick(ACK_TIMEOUT_MS);
        rig.tick(1);
        rig.tick(FINISH_MS - 1);
        assertThat(rig.closed()).isFalse();
        rig.tick(1);
        return rig.result(connection.closed());
    }
}
