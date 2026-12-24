package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.UnaryOperator;

final class NettyEngineReadPauseSupport {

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

    static final int SOCKET_SLACK = 1500;

    private NettyEngineReadPauseSupport() {}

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

    static void awaitReadPaused(final NettyEngineRig rig)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRigSupport.awaitTrue(() -> !rig.loop().autoReadEnabled());
        rig.loop().settleLoop();
        assertThat(rig.loop().autoReadEnabled()).isFalse();
    }

    static CloseNotice unresponsiveNotice(final NettyEngineRig rig)
            throws InterruptedException, ExecutionException, TimeoutException {
        rig.loop().tick(IDLE_INTERVAL_MS);
        rig.loop().tick(ACK_TIMEOUT_MS);
        assertThat(rig.local().closed()).isFalse();
        rig.loop().tick(1);
        rig.loop().tick(FINISH_MS);
        return rig.local().closeNotice();
    }

    static void ackPeer(final NettyEngineRig rig, final long stream) {
        rig.peer().respond(stream, 0, new byte[] {1});
    }

    static NettyEngineRig.Tuning tuning(final long ownStreams, final long peerStreams) {
        return new NettyEngineRig.Tuning()
                .config(config(ownStreams))
                .peerConfig(config(peerStreams))
                .perConnection(10_000)
                .closeFinish(Duration.ofMillis(FINISH_MS));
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
        return frame(NettyEngineRig.TYPE, 0, 0, 2L * (index + 1), new byte[100]);
    }

    static byte[] requestToServer(final int index) {
        return frame(NettyEngineRig.TYPE, 0, 0, 2L * index + 1, new byte[100]);
    }
}
