package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class TcpLoopback implements AutoCloseable {

    final SocketChannel client;
    private final TcpLoopbackPeer peerSocket;
    private final int clientPortNumber;

    private TcpLoopback(final SocketChannel client, final TcpLoopbackPeer peer, final int clientPort) {
        this.client = client;
        this.peerSocket = peer;
        this.clientPortNumber = clientPort;
    }

    static TcpLoopback open() throws IOException {
        return open(0);
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "The loopback fixture must read the ephemeral port assigned by ServerSocketChannel after bind.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static TcpLoopback open(final int bufferBytes) throws IOException {
        try (ServerSocketChannel server = ServerSocketChannel.open()) {
            if (bufferBytes > 0) {
                server.setOption(StandardSocketOptions.SO_RCVBUF, bufferBytes);
            }
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            final SocketChannel client = SocketChannel.open();
            if (bufferBytes > 0) {
                client.setOption(StandardSocketOptions.SO_RCVBUF, bufferBytes);
                client.setOption(StandardSocketOptions.SO_SNDBUF, bufferBytes);
            }
            final InetSocketAddress address = (InetSocketAddress) server.getLocalAddress();
            client.connect(address);
            final SocketChannel accepted = server.accept();
            if (bufferBytes > 0) {
                accepted.setOption(StandardSocketOptions.SO_SNDBUF, bufferBytes);
            }
            return new TcpLoopback(client, new TcpLoopbackPeer(accepted), address.getPort());
        }
    }

    int clientPort() {
        return clientPortNumber;
    }

    void closeClient() throws IOException {
        client.close();
    }

    TcpLoopbackPeer peer() {
        return peerSocket;
    }

    @Override
    public void close() throws IOException {
        IOException failure = null;
        try {
            client.close();
        } catch (IOException e) {
            failure = e;
        }
        try {
            peerSocket.close();
        } catch (IOException e) {
            if (failure == null) {
                failure = e;
            } else {
                failure.addSuppressed(e);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
