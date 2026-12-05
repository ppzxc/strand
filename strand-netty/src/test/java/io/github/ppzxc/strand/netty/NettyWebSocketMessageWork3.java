package io.github.ppzxc.strand.netty;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyWebSocketMessageWork3 extends NettyWebSocketMessageWork2 {
    int startServer() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return startServer(closeables.track(AppFixture.plain()));
    }

    static void sendTextFrame(final ServerSocket fake, final AtomicReference<Throwable> failure) {
        try (Socket socket = fake.accept()) {
            final String request = RawWebSocket.readHeaders(socket.getInputStream());
            final String key = RawWebSocket.header(request, "sec-websocket-key");
            socket.getOutputStream()
                    .write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                                    + "Sec-WebSocket-Accept: " + RawWebSocket.acceptFor(key)
                                    + "\r\n"
                                    + "Sec-WebSocket-Protocol: strand\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            RawWebSocket.write(
                    socket.getOutputStream(),
                    RawWebSocket.encode(RawWebSocket.TEXT, true, new byte[] {'h', 'i'}, false));
        } catch (IOException e) {
            failure.set(e);
        }
    }
}
