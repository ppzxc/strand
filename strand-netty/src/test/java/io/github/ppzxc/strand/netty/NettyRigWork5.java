package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyRigWork5 extends NettyRigWork4 implements AutoCloseable {
    void start() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        prepare();
        connection.startClient(target);
        listener.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        peer = new PeerLink(Endpoint.server(config), listener.accept());
        ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
    }

    void inSameStep(final Runnable before, final byte[] input)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        onLoop(() -> {
            before.run();
            channel.pipeline().fireChannelRead(Unpooled.wrappedBuffer(input));
        });
    }

    void settleLoop() throws InterruptedException, ExecutionException, TimeoutException {
        onLoop(() -> {});
    }

    CloseNotice closeNotice() throws InterruptedException, ExecutionException, TimeoutException {
        return result(connection.closed());
    }

    void settle() throws InterruptedException, ExecutionException, TimeoutException {
        final int before = peer.requestStreams().size();
        final RequestHandle sentinel = connection.request(Request.of(TYPE, new byte[0]));
        awaitTrue(() -> peer.requestStreams().size() > before);
        final long stream = peer.requestStreams().get(before);
        sentinelStreams.add(stream);
        peerRespond(stream, Status.OK, new byte[0]);
        awaitTrue(() -> sentinel.result().isDone());
    }

    @Override
    public void close() throws IOException {
        openGate();
        if (connection != null) {
            connection.abort();
        }
        if (peer != null) {
            peer.close();
        }
        if (listener != null) {
            listener.close();
        }
        fixture.close();
    }
}
