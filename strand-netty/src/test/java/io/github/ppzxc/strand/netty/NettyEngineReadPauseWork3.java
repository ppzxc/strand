package io.github.ppzxc.strand.netty;

import java.nio.ByteBuffer;
import java.time.Duration;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyEngineReadPauseWork3 extends NettyEngineReadPauseWork2 {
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
