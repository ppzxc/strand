package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.Event;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.ChannelOption;
import io.netty.channel.nio.NioEventLoopGroup;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.TooManyMethods")
@PolicyException(
        rule = "PMD.TooManyMethods",
        reason =
                "This test-only fixture keeps transport actions and observations behind its seam; collapsing them would restore direct driver access in tests.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class TcpFixture implements AutoCloseable {
    final NioEventLoopGroup group = new NioEventLoopGroup(1);
    final ServerSocket listener;
    final BoundaryChannel channel;
    final Socket peer;
    final Endpoint endpoint = OpenEndpoint.server();
    final TcpBufferLedger ledger = new TcpBufferLedger();
    final TcpOutputDriver driver;

    TcpFixture() throws IOException, InterruptedException {
        listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        listener.setReceiveBufferSize(4096);
        channel = (BoundaryChannel) new Bootstrap()
                .group(group)
                .channel(BoundaryChannel.class)
                .option(ChannelOption.SO_SNDBUF, 4096)
                .handler(new EmptyChannelInitializer())
                .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort()))
                .sync()
                .channel();
        peer = listener.accept();
        peer.setSoTimeout(10_000);
        driver = new TcpOutputDriver(channel, endpoint, ledger);
    }

    <T> T onLoop(final Callable<T> task) throws InterruptedException {
        return channel.eventLoop().submit(task).sync().getNow();
    }

    long request(final byte[] payload) throws InterruptedException {
        return onLoop(() -> {
            final long ticket = endpoint.request(OpenEndpoint.REQUEST_TYPE, payload);
            driver.pump();
            return ticket;
        });
    }

    void cancel(final long ticket) throws InterruptedException {
        onLoop(() -> {
            endpoint.cancelRequest(ticket);
            driver.pump();
            return null;
        });
    }

    void ping(final byte[] payload) throws InterruptedException {
        onLoop(() -> {
            endpoint.ping(payload);
            driver.pump();
            return null;
        });
    }

    List<Event> drainEvents() throws InterruptedException {
        return onLoop(() -> endpoint.drainEvents(Integer.MAX_VALUE));
    }

    List<Integer> reported() throws InterruptedException {
        return onLoop(driver::reported);
    }

    int zeroWrites() throws InterruptedException {
        return onLoop(driver::zeroWrites);
    }

    boolean allReleased() throws InterruptedException {
        return onLoop(ledger::allReleased);
    }

    int allocatedCount() throws InterruptedException {
        return onLoop(driver::allocatedCount);
    }

    boolean hasPendingOutput() throws InterruptedException {
        return onLoop(driver::hasPendingOutput);
    }

    void issueAndCancel(final int iteration, final byte[] payload, final BooleanSupplier pending)
            throws InterruptedException {
        OutputRace.issueAndCancel(
                iteration, driver::command, driver::enqueue, driver::enqueuePump, pending, endpoint, payload);
    }

    int saturate() throws InterruptedException {
        return onLoop(() -> {
            final ByteBuffer chunk = ByteBuffer.allocate(65_536);
            int total = 0;
            for (int i = 0; i < 4096; i++) {
                chunk.clear();
                final int bytesWritten = channel.writeAttempt(chunk);
                if (bytesWritten == 0) {
                    return total;
                }
                total += bytesWritten;
            }
            throw new IllegalStateException("socket did not saturate");
        });
    }

    byte[] read(final int count) throws IOException {
        final byte[] bytes = new byte[count];
        new DataInputStream(peer.getInputStream()).readFully(bytes);
        return bytes;
    }

    byte[] readToEnd() throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] chunk = new byte[8192];
        for (int n = peer.getInputStream().read(chunk);
                n >= 0;
                n = peer.getInputStream().read(chunk)) {
            out.write(chunk, 0, n);
        }
        return out.toByteArray();
    }

    void closeAndSettle() throws InterruptedException {
        channel.close().sync();
        channel.closeFuture().sync();
        onLoop(() -> null);
    }

    @Override
    @SuppressWarnings("PMD.UseTryWithResources")
    @PolicyException(
            rule = "PMD.UseTryWithResources",
            reason =
                    "Fixture-owned fields need Java 8-incompatible resource aliases; nested finally blocks preserve close order.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void close() throws IOException {
        try {
            channel.close().syncUninterruptibly();
        } finally {
            try {
                peer.close();
                listener.close();
            } finally {
                group.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly();
            }
        }
    }
}
