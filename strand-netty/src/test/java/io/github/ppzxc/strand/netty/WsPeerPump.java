package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.EndpointDriver;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

final class WsPeerPump {
    private final Socket socket;
    private final InputStream input;
    private final EndpointDriver driver;
    private final ReentrantLock lock;
    private final WsPeerFrames frames;
    private final List<Event> receivedEvents;
    private final AtomicBoolean peerEnded;
    private final AtomicBoolean silent;
    private final boolean autoPump;

    WsPeerPump(
            final Socket socket,
            final InputStream input,
            final EndpointDriver driver,
            final ReentrantLock lock,
            final WsPeerFrames frames,
            final List<Event> receivedEvents,
            final AtomicBoolean peerEnded,
            final AtomicBoolean silent,
            final boolean autoPump) {
        this.socket = socket;
        this.input = input;
        this.driver = driver;
        this.lock = lock;
        this.frames = frames;
        this.receivedEvents = receivedEvents;
        this.peerEnded = peerEnded;
        this.silent = silent;
        this.autoPump = autoPump;
    }

    void readLoop() {
        try {
            for (; ; ) {
                final RawWebSocket.Frame frame = RawWebSocket.read(input);
                frames.record(frame);
                if (frame.opcode == RawWebSocket.BINARY && autoPump && !silent.get()) {
                    lock.lock();
                    try {
                        driver.receiveUnit(frame.payload);
                        receivedEvents.addAll(driver.takeEvents());
                        pump();
                    } finally {
                        lock.unlock();
                    }
                }
            }
        } catch (IOException e) {
            peerEnded.set(true);
        }
    }

    void pump() {
        lock.lock();
        try {
            try {
                for (final OutboundMessage message : driver.flush()) {
                    RawWebSocket.write(
                            socket.getOutputStream(),
                            RawWebSocket.encode(RawWebSocket.BINARY, true, message.bytes(), true));
                }
            } catch (IOException e) {
                peerEnded.set(true);
            }
            receivedEvents.addAll(driver.takeEvents());
        } finally {
            lock.unlock();
        }
    }
}
