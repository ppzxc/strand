package io.github.ppzxc.strand.netty;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class RawWebSocketWork2 extends RawWebSocketWork {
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
    static final String CRLF = "\r\n";
    static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    static final SecureRandom RANDOM = new SecureRandom();

    static String upgradeRequest(
            final String path, final String host, final String key, final @Nullable String subprotocol) {
        return "GET " + path + " HTTP/1.1" + CRLF
                + "Host: " + host + CRLF
                + "Upgrade: websocket" + CRLF
                + "Connection: Upgrade" + CRLF
                + "Sec-WebSocket-Key: " + key + CRLF
                + "Sec-WebSocket-Version: 13" + CRLF
                + (subprotocol == null ? "" : "Sec-WebSocket-Protocol: " + subprotocol + CRLF)
                + CRLF;
    }

    static String newKey() {
        final byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        return Base64.getEncoder().encodeToString(nonce);
    }

    static String acceptFor(final String key) {
        try {
            return Base64.getEncoder()
                    .encodeToString(MessageDigest.getInstance("SHA-1")
                            .digest((key + GUID).getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String readHeaders(final InputStream input) throws IOException {
        final StringBuilder text = new StringBuilder();
        while (!text.toString().endsWith("\r\n\r\n")) {
            final int next = input.read();
            if (next < 0) {
                throw new EOFException("헤더를 마치기 전에 끊겼다: " + text);
            }
            text.append((char) next);
        }
        return text.toString();
    }

    static @Nullable String header(final String headers, final String name) {
        String value = "";
        boolean found = false;
        for (final String line : headers.split("\r\n", -1)) {
            final int colon = line.indexOf(':');
            if (colon > 0
                    && line.substring(0, colon).trim().toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT))) {
                value = line.substring(colon + 1).trim();
                found = true;
                break;
            }
        }
        return found ? value : null;
    }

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
}
