package io.github.ppzxc.strand.netty;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

final class NettyWebSocketHandshakeSupport {
    static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    static final String NOT_FOUND_STATUS = " 404";

    static final String CRLF = "\r\n";

    private NettyWebSocketHandshakeSupport() {}

    static String httpStatusLine(final int port, final String request)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            final OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            final ByteArrayOutputStream response = new ByteArrayOutputStream();
            final byte[] buffer = new byte[1024];
            final InputStream input = socket.getInputStream();
            for (int count = input.read(buffer); count >= 0; count = input.read(buffer)) {
                response.write(buffer, 0, count);
            }
            final String text = new String(response.toByteArray(), StandardCharsets.US_ASCII);
            return text.contains(CRLF) ? text.substring(0, text.indexOf(CRLF)) : text;
        }
    }

    static String responseHeaders(final int port, final String request) throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            return readHeaders(socket);
        }
    }

    static String upgradeRequest(final String path, final @Nullable String subprotocol) {
        return "GET " + path + " HTTP/1.1" + CRLF
                + "Host: localhost" + CRLF
                + "Upgrade: websocket" + CRLF
                + "Connection: Upgrade" + CRLF
                + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==" + CRLF
                + "Sec-WebSocket-Version: 13" + CRLF
                + (subprotocol == null ? "" : "Sec-WebSocket-Protocol: " + subprotocol + CRLF)
                + CRLF;
    }

    static String readHeaders(final Socket socket) throws IOException {
        socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        final StringBuilder text = new StringBuilder();
        final InputStream input = socket.getInputStream();
        while (!text.toString().endsWith("\r\n\r\n")) {
            final int next = input.read();
            if (next < 0) {
                break;
            }
            text.append((char) next);
        }
        return text.toString();
    }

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

    static void answerThenEnd(final ServerSocket fake, final String response) {
        try (Socket socket = fake.accept()) {
            readHeaders(socket);
            socket.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
            socket.shutdownOutput();
            socket.getInputStream().read();
        } catch (IOException failure) {
            throw new IllegalStateException("could not answer the WebSocket upgrade", failure);
        }
    }

    static void captureUpgradeRequest(final ServerSocket fake, final AtomicReference<String> seen) {
        try (Socket socket = fake.accept()) {
            seen.set(readHeaders(socket));
        } catch (IOException failure) {
            seen.set("I/O failure: " + failure);
        }
    }
}
