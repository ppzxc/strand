package io.github.ppzxc.strand.netty;

import io.netty.channel.ChannelOption;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.StandardSocketOptions;
import java.nio.channels.ServerSocketChannel;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.jspecify.annotations.Nullable;

final class NettyEngineRigSockets implements AutoCloseable {
    private final @Nullable ServerSocket clientListener;
    private final @Nullable ServerSocketChannel serverListener;
    private final @Nullable Socket serverSideSocket;
    private final StubChannel stubChannel;
    private final InetSocketAddress targetAddress;
    private final AtomicInteger floodedFrameCount = new AtomicInteger();
    private @Nullable Socket peerSocket;

    NettyEngineRigSockets(final ConnectionParams.Role role) throws IOException {
        if (role == ConnectionParams.Role.CLIENT) {
            clientListener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            serverListener = null;
            serverSideSocket = null;
            targetAddress = new InetSocketAddress(InetAddress.getLoopbackAddress(), clientListener.getLocalPort());
            stubChannel = new StubChannel();
            stubChannel.config().setOption(ChannelOption.SO_RCVBUF, NettyEngineRig.SMALL_BUFFER);
        } else {
            clientListener = null;
            serverListener = ServerSocketChannel.open();
            Objects.requireNonNull(serverListener)
                    .setOption(StandardSocketOptions.SO_RCVBUF, NettyEngineRig.SMALL_BUFFER);
            Objects.requireNonNull(serverListener).bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            final int port = Objects.requireNonNull(serverListener).socket().getLocalPort();
            serverSideSocket = new Socket();
            serverSideSocket.setSendBufferSize(NettyEngineRig.SMALL_BUFFER);
            serverSideSocket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            stubChannel = new StubChannel(Objects.requireNonNull(serverListener).accept());
            targetAddress = new InetSocketAddress(InetAddress.getLoopbackAddress(), serverSideSocket.getLocalPort());
        }
    }

    StubChannel channel() {
        return stubChannel;
    }

    InetSocketAddress target() {
        return targetAddress;
    }

    InetSocketAddress clientAddress() {
        return new InetSocketAddress(
                InetAddress.getLoopbackAddress(),
                Objects.requireNonNull(clientListener, "clientListener").getLocalPort());
    }

    Socket acceptPeer() throws IOException {
        Objects.requireNonNull(clientListener, "clientListener")
                .setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        final Socket accepted =
                Objects.requireNonNull(clientListener, "clientListener").accept();
        peerSocket = accepted;
        accepted.setSendBufferSize(NettyEngineRig.SMALL_BUFFER);
        return accepted;
    }

    Socket serverSide() {
        final Socket socket = Objects.requireNonNull(serverSideSocket, "serverSideSocket");
        peerSocket = socket;
        return socket;
    }

    CompletableFuture<@Nullable Void> flood(final int count, final IntFunction<byte[]> frameOf) {
        final CompletableFuture<@Nullable Void> done = new CompletableFuture<>();
        final Thread thread = new Thread(
                () -> {
                    try {
                        final OutputStream out =
                                Objects.requireNonNull(peerSocket, "peerSocket").getOutputStream();
                        for (int index = 0; index < count; index += 100) {
                            final int end = Math.min(count, index + 100);
                            out.write(batchBytes(frameOf, index, end));
                            floodedFrameCount.addAndGet(end - index);
                        }
                        out.flush();
                        done.complete(null);
                    } catch (IOException e) {
                        done.completeExceptionally(e);
                    }
                },
                "engine-rig-flood");
        thread.setDaemon(true);
        thread.start();
        return done;
    }

    int flooded() {
        return floodedFrameCount.get();
    }

    static byte[] batchBytes(final IntFunction<byte[]> frameOf, final int index, final int end) {
        final ByteArrayOutputStream batch = new ByteArrayOutputStream();
        for (int i = index; i < end; i++) {
            final byte[] frame = frameOf.apply(i);
            batch.write(frame, 0, frame.length);
        }
        return batch.toByteArray();
    }

    @Override
    public void close() throws IOException {
        if (clientListener != null) {
            clientListener.close();
        }
        if (serverListener != null) {
            serverListener.close();
        }
    }
}
