package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.netty.buffer.Unpooled;
import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

class NettyRigWork5 extends NettyRigWork4 implements Closeable {
    void start() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        prepare();
        requireConnection().startClient(target);
        requireListener().setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        peer = new PeerLink(Endpoint.server(config), requireListener().accept());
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
        return result(requireConnection().closed());
    }

    void settle() throws InterruptedException, ExecutionException, TimeoutException {
        final int before = requirePeer().requestStreams().size();
        final RequestHandle sentinel = requireConnection().request(Request.of(TYPE, new byte[0]));
        awaitTrue(() -> requirePeer().requestStreams().size() > before);
        final long stream = requirePeer().requestStreams().get(before);
        sentinelStreams.add(stream);
        peerRespond(stream, Status.OK, new byte[0]);
        awaitTrue(() -> sentinel.result().isDone());
    }

    @Override
    public void close() throws IOException {
        openGate();
        if (connection != null) {
            requireConnection().abort();
        }
        if (peer != null) {
            requirePeer().close();
        }
        if (listener != null) {
            requireListener().close();
        }
        fixture.close();
    }
}
