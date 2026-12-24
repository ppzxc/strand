package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.EndpointDriver;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

final class WsPeer implements Closeable {
    private final Socket socket;
    private final EndpointDriver driver;
    private final List<Event> receivedEvents = new CopyOnWriteArrayList<>();
    private final WsPeerFrames inbox = new WsPeerFrames();
    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicBoolean peerEnded = new AtomicBoolean();
    private final AtomicBoolean silent = new AtomicBoolean();
    private final WsPeerPump pump;

    WsPeer(final Socket socket, final InputStream input, final EndpointConfig config, final boolean autoPump) {
        this.socket = socket;
        this.driver = EndpointDriver.create(Endpoint.client(config))
                .anonymousOnly(OptionalLong.empty())
                .space(CollectionSpace.of(1 << 16, 1 << 16))
                .eventBatch(1024)
                .eagerEvents(true)
                .messageChannel(true);
        this.pump = new WsPeerPump(socket, input, driver, lock, inbox, receivedEvents, peerEnded, silent, autoPump);
        final Thread thread = new Thread(pump::readLoop, "ws-peer");
        thread.setDaemon(true);
        thread.start();
        if (autoPump) {
            pump.pump();
        }
    }

    WsPeerFrames frames() {
        return inbox;
    }

    void goSilent() {
        silent.set(true);
    }

    List<byte[]> runDetached(final Consumer<Endpoint> action) {
        lock.lock();
        try {
            final List<byte[]> captured = new ArrayList<>();
            action.accept(driver.endpoint());
            for (final OutboundMessage message : driver.flush()) {
                captured.add(message.bytes());
            }
            receivedEvents.addAll(driver.takeEvents());
            return captured;
        } finally {
            lock.unlock();
        }
    }

    void run(final Consumer<Endpoint> action) {
        lock.lock();
        try {
            action.accept(driver.endpoint());
            pump.pump();
        } finally {
            lock.unlock();
        }
    }

    void sendRaw(final byte[] bytes) throws IOException {
        lock.lock();
        try {
            RawWebSocket.write(socket.getOutputStream(), bytes);
        } finally {
            lock.unlock();
        }
    }

    List<Event> events() {
        return new ArrayList<>(receivedEvents);
    }

    boolean sawClosed() {
        return events().stream().anyMatch(event -> event.kind() == Event.Kind.CLOSED);
    }

    boolean ended() {
        return peerEnded.get();
    }

    void disconnect() {
        try {
            socket.close();
        } catch (IOException e) {
            peerEnded.set(true);
        }
    }

    @Override
    public void close() {
        disconnect();
    }
}
