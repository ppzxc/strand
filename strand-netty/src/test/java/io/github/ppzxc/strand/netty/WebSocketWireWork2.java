package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.NullMarked;

@NullMarked
class WebSocketWireWork2 extends WebSocketWireWork {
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
