package io.github.ppzxc.strand.netty;

import java.io.IOException;
import java.io.InputStream;
import org.jspecify.annotations.NullMarked;

@NullMarked
class RawWebSocketWork4 extends RawWebSocketWork3 {
    static RawWebSocket.Frame read(final InputStream input) throws IOException {
        final int first = readByte(input);
        final int second = readByte(input);
        final boolean masked = (second & 0x80) != 0;
        long length = second & 0x7f;
        if (length == TWO_BYTE_LENGTH) {
            length = ((long) readByte(input) << 8) | readByte(input);
        } else if (length == EIGHT_BYTE_LENGTH) {
            length = 0;
            for (int i = 0; i < 8; i++) {
                length = (length << 8) | readByte(input);
            }
        }
        final byte[] key = new byte[4];
        if (masked) {
            readFully(input, key);
        }
        final byte[] payload = new byte[(int) length];
        readFully(input, payload);
        if (masked) {
            for (int i = 0; i < payload.length; i++) {
                payload[i] ^= key[i % 4];
            }
        }
        return new RawWebSocket.Frame(first & 0x0f, (first & 0x80) != 0, payload);
    }
}
