package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.EndpointDriver;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.InputStream;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

@NullMarked
class WsPeerWork {
    Socket socket;
    InputStream input;
    EndpointDriver driver;
    final List<Event> receivedEvents = new CopyOnWriteArrayList<>();
    final List<RawWebSocket.Frame> controlFrames = new CopyOnWriteArrayList<>();
    final List<RawWebSocket.Frame> receivedTexts = new CopyOnWriteArrayList<>();
    final List<byte[]> binaryPayloads = new CopyOnWriteArrayList<>();
    final List<String> arrivalLog = new CopyOnWriteArrayList<>();
    final ReentrantLock lock = new ReentrantLock();
    final AtomicBoolean peerEnded = new AtomicBoolean();
    final AtomicBoolean silent = new AtomicBoolean();
    boolean autoPump;
}
