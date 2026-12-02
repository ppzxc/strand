package io.github.ppzxc.strand.netty;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Locale;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyWebSocketWork3 extends NettyWebSocketWork2 {
    static void answerUpgradeWithoutSubprotocol(final ServerSocket fake) {
        try (Socket socket = fake.accept()) {
            final String request = readHeaders(socket);
            String key = null;
            for (final String line : request.split(CRLF, -1)) {
                if (line.toLowerCase(Locale.ROOT).startsWith("sec-websocket-key:")) {
                    key = line.substring(line.indexOf(':') + 1).trim();
                }
            }
            final String accept = Base64.getEncoder()
                    .encodeToString(MessageDigest.getInstance("SHA-1")
                            .digest((key + GUID).getBytes(StandardCharsets.US_ASCII)));
            socket.getOutputStream()
                    .write(("HTTP/1.1 101 Switching Protocols\r\n"
                                    + "Upgrade: websocket\r\n"
                                    + "Connection: Upgrade\r\n"
                                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            socket.getInputStream().read();
        } catch (IOException | GeneralSecurityException failure) {
            throw new IllegalStateException("could not answer the WebSocket upgrade", failure);
        }
    }
}
