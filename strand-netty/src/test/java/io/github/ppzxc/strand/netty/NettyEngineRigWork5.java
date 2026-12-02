package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.IntFunction;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyEngineRigWork5 extends NettyEngineRigWork4 implements AutoCloseable {
    NettyEngineRigWork5(
            final ConnectionParams.Role role,
            final @Nullable RequestHandler handler,
            final NettyEngineRig.Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        super(role, handler, tuning);
    }

    long used(final Resource resource) {
        return connection.resourceUsage(resource).current();
    }

    @Override
    public void close() throws IOException {
        connection.abort();
        if (peer != null) {
            peer.close();
        }
        if (clientListener != null) {
            clientListener.close();
        }
        if (serverListener != null) {
            serverListener.close();
        }
        fixture.close();
    }

    static byte[] batchBytes(final IntFunction<byte[]> frameOf, final int index, final int end) {
        final ByteArrayOutputStream batch = new ByteArrayOutputStream();
        for (int i = index; i < end; i++) {
            final byte[] frame = frameOf.apply(i);
            batch.write(frame, 0, frame.length);
        }
        return batch.toByteArray();
    }
}
