package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.AfterEach;

@SuppressWarnings("NullAway.Init")
class EngineReadPauseFixture {
    static final int PING_TYPE = 0x0002;
    static final int HEADER = 20;
    static final int MAX_FRAME_SIZE = 16_384;
    static final long UNRESPONSIVE_CODE = 6;
    static final long ACK_TIMEOUT_MS = 1000;
    static final long IDLE_INTERVAL_MS = 3000;
    static final long FINISH_MS = 100;
    static final int PING_FRAME = HEADER + 8;
    static final int FLOOD_SIZE = 20_000;
    static final long PLENTY = 100_000_000;

    static final long STALLING_PER_CONN = 8;
    static final int RIG_STREAMS = 8;

    static final long STALL_SETTLE_MS = 200;
    static final long STALL_OBSERVE_MS = 1000;
    static final long STALL_AWAITS = 100;

    final FloodPassage flood = new FloodPassage();

    EngineRig rig;

    @AfterEach
    @SuppressWarnings("RedundantNullCheck")
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    static UnaryOperator<EndpointConfig> config(final long maxStreams) {
        return config -> config.maxFrameSize(MAX_FRAME_SIZE)
                .maxConcurrentStreams(maxStreams)
                .ackTimeoutMs(ACK_TIMEOUT_MS)
                .idleIntervalMs(IDLE_INTERVAL_MS);
    }

    EngineRigTuning tuning(final long ownStreams, final long peerStreams) {
        return new EngineRigTuning()
                .config(config(ownStreams))
                .peerConfig(config(peerStreams))
                .passage(flood::around)
                .perConnection(10_000)
                .closeFinish(Duration.ofMillis(FINISH_MS));
    }

    void tick(final long millis) {
        rig.controls().clockControl().advance(Duration.ofMillis(millis));
        rig.controls().driver().settle();
    }

    static byte[] frame(final int type, final int flags, final int status, final long streamId, final byte[] payload) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final int length = HEADER - 4 + payload.length;
        out.write(length >>> 24);
        out.write(length >>> 16);
        out.write(length >>> 8);
        out.write(length);
        out.write(type >>> 8);
        out.write(type);
        out.write(flags);
        out.write(status);
        for (int shift = 56; shift >= 0; shift -= 8) {
            out.write((int) (streamId >>> shift));
        }
        out.write(0);
        out.write(0);
        out.write(0);
        out.write(0);
        out.write(payload, 0, payload.length);
        return out.toByteArray();
    }

    static byte[] ping(final int index) {
        return frame(
                PING_TYPE,
                0,
                0,
                0,
                ByteBuffer.allocate(Long.BYTES).putLong(index).array());
    }

    static byte[] requestToClient(final int index) {
        return frame(EngineRig.TYPE, 0, 0, 2L * (index + 1), new byte[100]);
    }

    static byte[] requestToServer(final int index) {
        return frame(EngineRig.TYPE, 0, 0, 2L * index + 1, new byte[100]);
    }

    void expectUnresponsiveClose() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        tick(IDLE_INTERVAL_MS);
        tick(ACK_TIMEOUT_MS);
        assertThat(rig.controls().connectionControl().isClosed()).isFalse();
        tick(1);
        tick(FINISH_MS);
        final CloseNotice notice = rig.controls().connectionControl().closeNotice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        assertThat(notice.errorCode()).isEqualTo(UNRESPONSIVE_CODE);
    }

    static void waitFor(final BooleanSupplier condition) throws InterruptedException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean() && System.nanoTime() < limit) {
            TimeUnit.MILLISECONDS.sleep(5);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }
}
