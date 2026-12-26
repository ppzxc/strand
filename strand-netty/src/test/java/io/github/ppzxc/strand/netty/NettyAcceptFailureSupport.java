package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.netty.internal.StrandServerChannel;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

final class NettyAcceptFailureSupport {
    private final Queue<Runnable> appTasks = new ConcurrentLinkedQueue<>();
    private final TrackedResources closeables;
    private final AppFixture fixture;
    private final List<String> notified;
    private final AtomicBoolean rejecting;

    NettyAcceptFailureSupport(
            final TrackedResources closeables,
            final AppFixture fixture,
            final List<String> notified,
            final AtomicBoolean rejecting) {
        this.closeables = closeables;
        this.fixture = fixture;
        this.notified = notified;
        this.rejecting = rejecting;
    }

    EmbeddedChannel embeddedListener() {
        final NettyStrandServer server = AppSupport.acceptingServer(fixture)
                .executor(this::enqueue)
                .handler(r -> {})
                .onAcceptFailure(this::record)
                .build();
        final EmbeddedChannel listening =
                new EmbeddedChannel(server.new Admission(new InetSocketAddress(0), Transport.tcp()).new Acceptor());
        closeables.track(listening::finishAndReleaseAll);
        return listening;
    }

    private void enqueue(final Runnable task) {
        if (rejecting.get()) {
            throw new RejectedExecutionException("테스트가 거절한다");
        }
        appTasks.add(task);
    }

    void record(final Throwable cause) {
        notified.add(String.valueOf(cause.getMessage()));
        if (Objects.equals(cause.getMessage(), "throw")) {
            throw new IllegalStateException("callback failure");
        }
    }

    void runAppTasks() {
        for (Runnable task = appTasks.poll(); task != null; task = appTasks.poll()) {
            task.run();
        }
    }

    SocketChannel acceptedSocket() throws IOException {
        try (ServerSocketChannel listening = ServerSocketChannel.open()) {
            listening.bind(AppSupport.anyLoopback());
            closeables.track(SocketChannel.open(listening.getLocalAddress()));
            return closeables.track(listening.accept());
        }
    }

    static void fail(final ChannelPipeline pipeline, final String message) {
        pipeline.fireExceptionCaught(new IOException(message));
    }

    static void failOnLoop(final StrandServerChannel listening, final String message)
            throws InterruptedException, ExecutionException, TimeoutException {
        AppFixture.get(listening.pipeline().channel().eventLoop().submit(() -> fail(listening.pipeline(), message)));
    }
}
