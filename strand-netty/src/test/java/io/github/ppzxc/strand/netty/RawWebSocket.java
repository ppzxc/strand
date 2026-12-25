package io.github.ppzxc.strand.netty;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

final class RawWebSocket {
    static final int CONTINUATION = 0x0;
    static final int TEXT = 0x1;
    static final int BINARY = 0x2;
    static final int CLOSE = 0x8;
    static final int PING = 0x9;
    static final int PONG = 0xA;
    static final int SHORT_LIMIT = 125;
    static final int TWO_BYTE_LENGTH = 126;
    static final int EIGHT_BYTE_LENGTH = 127;
    static final int MAX_16BIT = 65_535;
    static final SecureRandom RANDOM = new SecureRandom();

    private RawWebSocket() {}

    static byte[] encode(final int opcode, final boolean fin, final byte[] payload, final boolean mask) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write((fin ? 0x80 : 0) | opcode);
        final int maskBit = mask ? 0x80 : 0;
        if (payload.length <= SHORT_LIMIT) {
            out.write(maskBit | payload.length);
        } else if (payload.length <= MAX_16BIT) {
            out.write(maskBit | TWO_BYTE_LENGTH);
            out.write(payload.length >> 8);
            out.write(payload.length);
        } else {
            out.write(maskBit | EIGHT_BYTE_LENGTH);
            for (int shift = 56; shift >= 0; shift -= 8) {
                out.write((int) (((long) payload.length >> shift) & 0xff));
            }
        }
        if (mask) {
            final byte[] key = new byte[4];
            RANDOM.nextBytes(key);
            out.write(key, 0, 4);
            for (int i = 0; i < payload.length; i++) {
                out.write(payload[i] ^ key[i % 4]);
            }
        } else {
            out.write(payload, 0, payload.length);
        }
        return out.toByteArray();
    }

    static byte[] headerClaiming(final int opcode, final boolean fin, final long claimedLength, final boolean mask) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write((fin ? 0x80 : 0) | opcode);
        final int maskBit = mask ? 0x80 : 0;
        out.write(maskBit | 127);
        for (int shift = 56; shift >= 0; shift -= 8) {
            out.write((int) ((claimedLength >> shift) & 0xff));
        }
        if (mask) {
            out.write(new byte[4], 0, 4);
        }
        return out.toByteArray();
    }

    static byte[] closePayload(final int status) {
        return new byte[] {(byte) (status >> 8), (byte) status};
    }

    static void write(final OutputStream out, final byte[] bytes) throws IOException {
        out.write(bytes);
        out.flush();
    }

    static int readByte(final InputStream input) throws IOException {
        final int value = input.read();
        if (value < 0) {
            throw new EOFException();
        }
        return value;
    }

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

    static final class Frame {
        final int opcode;
        final boolean fin;

        final byte[] payload;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        Frame(final int opcode, final boolean fin, final byte[] payload) {
            this.opcode = opcode;
            this.fin = fin;
            this.payload = payload;
        }

        byte[] binaryPayload() {
            return opcode == BINARY ? payload.clone() : new byte[0];
        }

        int closeStatus() {
            return payload.length >= 2 ? ((payload[0] & 0xff) << 8) | (payload[1] & 0xff) : -1;
        }

        String closeReason() {
            return payload.length > 2 ? new String(payload, 2, payload.length - 2, StandardCharsets.UTF_8) : "";
        }
    }
}
