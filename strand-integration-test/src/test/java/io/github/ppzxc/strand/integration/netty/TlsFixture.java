package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.Event;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelOption;
import io.netty.channel.nio.NioEventLoopGroup;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.GeneralSecurityException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.TooManyMethods")
@PolicyException(
        rule = "PMD.TooManyMethods",
        reason =
                "This test-only fixture keeps transport actions and observations behind its seam; collapsing them would restore direct driver access in tests.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class TlsFixture implements AutoCloseable {
    final NioEventLoopGroup group = new NioEventLoopGroup(1);
    final ExecutorService serverThread = Executors.newSingleThreadExecutor();
    final SSLServerSocket server;
    final BoundaryChannel channel;
    final SSLSocket peer;
    final Endpoint endpoint = OpenEndpoint.server();
    final TlsOutputStats stats;
    final TlsOutputDriver driver;

    TlsFixture(final String protocol, final int reservedPackets)
            throws IOException, GeneralSecurityException, InterruptedException {
        final SSLContext context = TlsProbeKeys.context();
        server = TlsProbeKeys.createServerSocket(context);
        server.setReceiveBufferSize(4096);
        server.setEnabledProtocols(new String[] {protocol});
        final Future<SSLSocket> accepted = serverThread.submit(() -> {
            final SSLSocket socket = (SSLSocket) server.accept();
            socket.setSoTimeout(10_000);
            socket.startHandshake();
            return socket;
        });
        channel = (BoundaryChannel) new Bootstrap()
                .group(group)
                .channel(BoundaryChannel.class)
                .option(ChannelOption.SO_SNDBUF, 4096)
                .handler(new EmptyChannelInitializer())
                .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getLocalPort()))
                .sync()
                .channel();
        final SSLEngine engine = onLoop(() -> TlsHandshake.handshakeClient(context, channel, protocol));
        try {
            peer = accepted.get(10, TimeUnit.SECONDS);
        } catch (final ExecutionException | TimeoutException failure) {
            throw new AssertionError("TLS peer did not complete the handshake", failure);
        }
        final Deque<ByteBuf> ciphertext = new ArrayDeque<>();
        final TlsOutputBook book = new TlsOutputBook();
        stats = new TlsOutputStats(engine, ciphertext, endpoint, book);
        driver = onLoop(() -> new TlsOutputDriver(channel, endpoint, engine, reservedPackets, ciphertext, book));
    }

    void blockSocket(final byte[] ping) throws InterruptedException {
        for (int i = 0; i < 100_000; i++) {
            final int zerosBefore = onLoop(stats::zeroCiphertextWrites);
            onLoop(() -> {
                endpoint.ping(ping);
                driver.pump();
                return null;
            });
            final boolean stuck = onLoop(() -> stats.zeroCiphertextWrites() > zerosBefore
                    && stats.queuedCiphertextBytes() > 0
                    && !stats.hasPendingOutput());
            if (!stuck) {
                continue;
            }
            final int written = sum(onLoop(stats::ciphertextWrites));
            Thread.sleep(30);
            if (sum(onLoop(stats::ciphertextWrites)) == written
                    && onLoop(stats::queuedCiphertextBytes) > 0
                    && !onLoop(stats::hasPendingOutput)) {
                return;
            }
        }
        throw new AssertionError("socket never stably blocked");
    }

    boolean withdrawRequestBeforePlaintext(final byte[] payload) throws InterruptedException {
        return onLoop(() -> {
            final long ticket = endpoint.request(OpenEndpoint.REQUEST_TYPE, payload);
            driver.pump();
            final List<Integer> reports = stats.plaintextReports();
            if (reports.get(reports.size() - 1) != 0 || stats.budgetBlocks() == 0) {
                return false;
            }
            endpoint.cancelRequest(ticket);
            return true;
        });
    }

    int[] finalPlaintextState(final byte[] payload) throws InterruptedException {
        return onLoop(() -> {
            final int writtenBefore = sum(stats.ciphertextWrites());
            endpoint.request(OpenEndpoint.REQUEST_TYPE, payload);
            driver.pump();
            final List<Integer> reports = stats.plaintextReports();
            final int written = sum(stats.ciphertextWrites());
            return new int[] {
                reports.get(reports.size() - 1),
                written - writtenBefore,
                stats.queuedCiphertextBytes(),
                stats.tlsOutboundOpen() ? 1 : 0,
                channel.isOpen() ? 1 : 0
            };
        });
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

    List<Integer> plaintextReports() throws InterruptedException {
        return onLoop(stats::plaintextReports);
    }

    List<Integer> ciphertextWrites() throws InterruptedException {
        return onLoop(stats::ciphertextWrites);
    }

    void cancel(final long ticket) throws InterruptedException {
        onLoop(() -> {
            endpoint.cancelRequest(ticket);
            driver.pump();
            return null;
        });
    }

    List<Event> drainEvents() throws InterruptedException {
        return onLoop(() -> endpoint.drainEvents(Integer.MAX_VALUE));
    }

    int budgetBlocks() throws InterruptedException {
        return onLoop(stats::budgetBlocks);
    }

    int zeroCiphertextWrites() throws InterruptedException {
        return onLoop(stats::zeroCiphertextWrites);
    }

    int partialCiphertextWrites() throws InterruptedException {
        return onLoop(stats::partialCiphertextWrites);
    }

    boolean allReleased() throws InterruptedException {
        return onLoop(stats::allReleased);
    }

    void closeGracefully() {
        driver.closeGracefully();
    }

    void awaitChannelClose() throws InterruptedException {
        channel.closeFuture().sync();
    }

    void settleEventLoop() throws InterruptedException {
        onLoop(() -> null);
    }

    boolean tlsOutboundDone() throws InterruptedException {
        return onLoop(stats::tlsOutboundDone);
    }

    boolean channelOpen() {
        return channel.isOpen();
    }

    boolean hasPendingOutputOrCiphertext() throws InterruptedException {
        return onLoop(() -> stats.hasPendingOutput() || stats.queuedCiphertextBytes() > 0);
    }

    void issueAndCancel(final int iteration, final byte[] payload, final BooleanSupplier pending)
            throws InterruptedException {
        OutputRace.issueAndCancel(
                iteration, driver::command, driver::enqueue, driver::enqueuePump, pending, endpoint, payload);
    }

    void awaitChannelCloseAndSettle() throws InterruptedException {
        channel.closeFuture().sync();
        settleEventLoop();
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

    private static int sum(final List<Integer> values) {
        int sum = 0;
        for (final int value : values) {
            sum += value;
        }
        return sum;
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
                server.close();
            } finally {
                serverThread.shutdownNow();
                group.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly();
            }
        }
    }
}
