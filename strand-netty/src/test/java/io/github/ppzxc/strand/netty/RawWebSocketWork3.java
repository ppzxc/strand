package io.github.ppzxc.strand.netty;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import org.jspecify.annotations.NullMarked;

@NullMarked
class RawWebSocketWork3 extends RawWebSocketWork2 {
    static void readFully(final InputStream input, final byte[] into) throws IOException {
        int offset = 0;
        while (offset < into.length) {
            final int count = input.read(into, offset, into.length - offset);
            if (count < 0) {
                throw new EOFException();
            }
            offset += count;
        }
    }
}
