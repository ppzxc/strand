package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NettyWebSocketWork2 extends NettyWebSocketWork {
    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static AppFixture fixture() {
        return AppFixture.plain();
    }

    static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static NettyStrandServer echoServer(
            final AppFixture fixture, final @Nullable AtomicReference<PreparationFailure> failure) {
        final NettyStrandServer.Builder builder = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(request -> request.respond(Status.OK, request.payload()));
        if (failure != null) {
            builder.onConnectionFailure(failure::set);
        }
        return builder.build();
    }

    Listener listen(final NettyStrandServer server, final Transport transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback(), transport));
        closeables.track(listener::close);
        return listener;
    }

    static RequestResult requestWhenReady(
            final AppFixture fixture, final NettyStrandConnection connection, final byte[] body)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        RequestResult result =
                fixture.result(connection.request(Request.of(TYPE, body)).result());
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (result.status() == Status.UNAVAILABLE
                && result.certainty() == Certainty.NOT_PROCESSED
                && System.nanoTime() < limit) {
            Thread.sleep(10);
            result = fixture.result(connection.request(Request.of(TYPE, body)).result());
        }
        return result;
    }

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

    static <T> void awaitNotNull(final AtomicReference<T> reference)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (reference.get() == null && System.nanoTime() < limit) {
            Thread.sleep(10);
        }
        assertThat(reference.get()).as("기다리던 값").isNotNull();
    }
}
