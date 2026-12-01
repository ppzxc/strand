package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class EngineBlockedWriteFixture {
    static final long ACK_TIMEOUT_MS = 1000;
    static final long IDLE_INTERVAL_MS = 3000;
    static final long FINISH_MS = 100;
    static final long UNRESPONSIVE_CODE = 6;
    static final long PLENTY = 1_000_000;
    static final byte[] BODY = new byte[50];

    @Nullable
    EngineRig rig;

    @Nullable
    EngineRigPassageWriteControl passage;

    @Nullable
    EngineRigPeerControl peer;

    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    static EngineRigTuning tuning() {
        return new EngineRigTuning()
                .config(config -> config.ackTimeoutMs(ACK_TIMEOUT_MS).idleIntervalMs(IDLE_INTERVAL_MS))
                .closeFinish(Duration.ofMillis(FINISH_MS));
    }

    static RequestHandle send(final NioStrandConnection connection) {
        return connection.request(Request.of(EngineRig.TYPE, BODY));
    }

    void useRig(final EngineRig value) {
        rig = value;
        passage = value.controls().passageControl().writes();
        peer = value.controls().peerControl();
    }

    void tick(final long millis) {
        rig.controls().clockControl().advance(Duration.ofMillis(millis));
        rig.controls().driver().settle();
    }

    void expectUnresponsiveCloseRightAfterTheAckWait()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        tick(IDLE_INTERVAL_MS);
        tick(ACK_TIMEOUT_MS);
        tick(1);
        tick(FINISH_MS - 1);
        final NioStrandConnection connection = peer.connection();
        assertThat(connection.closed().isDone()).isFalse();
        tick(1);
        assertThat(connection.closed().isDone()).isTrue();
        final CloseNotice notice = connection.closed().resultNow();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        assertThat(notice.errorCode()).isEqualTo(UNRESPONSIVE_CODE);
    }
}
