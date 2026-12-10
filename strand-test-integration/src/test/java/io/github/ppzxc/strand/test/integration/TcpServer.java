package io.github.ppzxc.strand.test.integration;

import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.IntUnaryOperator;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class TcpServer implements AutoCloseable {

    private static final ConcurrentMap<Integer, TcpServer> BY_PORT = new ConcurrentHashMap<>();

    private final TransportWire.Server server;
    private final int boundPort;
    private final List<WirePeer> peers = new CopyOnWriteArrayList<>();
    private final BlockingQueue<WirePeer> accepted = new LinkedBlockingQueue<>();

    private TcpServer(final Transport transport, final @Nullable IntUnaryOperator statusForType) {
        final TransportWire wire = transport.wire();
        this.server = wire.startServer(connection -> {
            final WirePeer.Inbox inbox = new WirePeer.Inbox();
            final WirePeer peer = new WirePeer(connection, null, wire.claimPassage(true), inbox);
            peers.add(peer);
            accepted.add(peer);
            return inbox.handler(statusForType);
        });
        this.boundPort = server.port();
        BY_PORT.put(boundPort, this);
    }

    static TcpServer start(final Transport transport) {
        return start(transport, null);
    }

    static TcpServer start(final Transport transport, final @Nullable IntUnaryOperator statusForType) {
        return new TcpServer(transport, statusForType);
    }

    static @Nullable TcpServer byPort(final int port) {
        return BY_PORT.get(port);
    }

    int port() {
        return boundPort;
    }

    WirePeer awaitPeer() throws InterruptedException {
        final WirePeer peer = accepted.poll(Fixtures.TIMEOUT_MS, TimeUnit.MILLISECONDS);
        if (peer == null) {
            throw new AssertionError("서버에 연결이 " + Fixtures.TIMEOUT_MS + "ms 안에 들어오지 않았다");
        }
        return peer;
    }

    @Nullable
    WirePeer pollPeer() {
        return accepted.poll();
    }

    @Override
    public void close() {
        BY_PORT.remove(boundPort);
        server.closeListener();
        peers.forEach(WirePeer::close);
        try {
            server.shutdown().get(Fixtures.TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
        } catch (final ExecutionException | TimeoutException failure) {
            throw new AssertionError("서버가 " + Fixtures.TIMEOUT_MS + "ms 안에 종료되지 않았다", failure);
        }
    }
}
