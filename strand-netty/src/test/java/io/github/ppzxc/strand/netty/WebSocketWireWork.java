package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.netty.internal.WireMessage;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
class WebSocketWireWork {
    static final String UPGRADE_HEADERS = "Upgrade: websocket\r\nConnection: Upgrade\r\n"
            + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Protocol: strand\r\n";
    static final int MAX = 1024;
    final byte[] binarySource = {1, 2, 3};
    final WireMessage binaryMessage = WireMessage.binary(binarySource);
}
