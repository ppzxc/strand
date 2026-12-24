package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class WebSocketWireSupport {

    static final String UPGRADE_HEADERS = "Upgrade: websocket\r\nConnection: Upgrade\r\n"
            + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Protocol: strand\r\n";

    static final int MAX = 1024;

    private WebSocketWireSupport() {}

    static byte[] clientFrame(final int opcode, final boolean fin, final byte[] payload) {
        return RawWebSocket.encode(opcode, fin, payload, true);
    }

    static RawWebSocket.Frame onlyFrame(final byte[] wire) throws IOException {
        assertThat(wire).as("expected websocket wire output").isNotEmpty();
        return RawWebSocket.read(new ByteArrayInputStream(wire));
    }

    static String upgrade(final String path, final String headers) {
        return "GET " + path + " HTTP/1.1\r\nHost: h\r\n" + headers + "\r\n";
    }

    static byte[] ascii(final String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
