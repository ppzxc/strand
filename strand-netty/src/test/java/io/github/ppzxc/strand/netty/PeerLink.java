package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import java.net.Socket;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class PeerLink extends PeerLinkWork4 {
    PeerLink(final Endpoint peer, final Socket socket) {
        super();
        this.peer = peer;
        this.socket = socket;
        final Thread thread = new Thread(this::readLoop, "peer-link");
        thread.setDaemon(true);
        thread.start();
    }
}
