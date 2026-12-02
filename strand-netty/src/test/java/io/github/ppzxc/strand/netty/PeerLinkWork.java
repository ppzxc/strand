package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.Event;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

@NullMarked
class PeerLinkWork {
    Endpoint peer;
    Socket socket;
    final List<Event> receivedEvents = new ArrayList<>();
    final AtomicBoolean connectionEnded = new AtomicBoolean();
    final ReentrantLock lock = new ReentrantLock();
}
