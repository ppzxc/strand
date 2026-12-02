package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NettyEngineReadPauseWork2 extends NettyEngineReadPauseWork {
    @AfterEach
    void tearDown() throws IOException {
        if (rig != null) {
            rig.close();
        }
    }

    static UnaryOperator<EndpointConfig> config(final long streamLimit) {
        return config -> config.maxFrameSize(MAX_FRAME_SIZE)
                .maxConcurrentStreams(streamLimit)
                .ackTimeoutMs(ACK_TIMEOUT_MS)
                .idleIntervalMs(IDLE_INTERVAL_MS);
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

    void awaitReadPaused() throws InterruptedException, ExecutionException, TimeoutException {
        NettyRig.awaitTrue(() -> !rig.autoReadEnabled());
        rig.settleLoop();
        assertThat(rig.autoReadEnabled()).isFalse();
    }

    CloseNotice unresponsiveNotice() throws InterruptedException, ExecutionException, TimeoutException {
        rig.tick(IDLE_INTERVAL_MS);
        rig.tick(ACK_TIMEOUT_MS);
        assertThat(rig.closed()).isFalse();
        rig.tick(1);
        rig.tick(FINISH_MS);
        return rig.closeNotice();
    }

    static void ackPeer(final NettyEngineRig rig, final long stream) {
        rig.peerRespond(stream, 0, new byte[] {1});
    }
}
