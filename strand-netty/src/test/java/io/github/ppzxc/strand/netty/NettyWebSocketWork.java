package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.testing.TrackedResources;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyWebSocketWork {
    static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    static final String WEBSOCKET_PATH = "/strand";
    static final String SUBPROTOCOL = "strand";
    static final String NOT_FOUND_STATUS = " 404";
    static final String CRLF = "\r\n";
    final TrackedResources closeables = new TrackedResources();
}
