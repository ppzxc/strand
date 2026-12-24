package io.github.ppzxc.strand.netty;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

final class RawWebSocketHandshake {
    static final String CRLF = "\r\n";
    static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    static final SecureRandom RANDOM = new SecureRandom();

    private RawWebSocketHandshake() {}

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
}
