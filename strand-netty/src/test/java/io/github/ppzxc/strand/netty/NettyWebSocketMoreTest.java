package io.github.ppzxc.strand.netty;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyWebSocketMoreTest extends NettyWebSocketWork3 {
    @Test
    void clientRequestsTheStrandSubprotocolPathAndHost()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        final AtomicReference<String> seen = new AtomicReference<>();
        try (ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Thread server = new Thread(
                    () -> {
                        try (Socket socket = fake.accept()) {
                            seen.set(readHeaders(socket));
                        } catch (IOException failure) {
                            seen.set("I/O failure: " + failure);
                        }
                    },
                    "fake-ws-server");
            server.setDaemon(true);
            server.start();
            final NettyStrandClient client = fixture.clientBuilder().build();
            final InetSocketAddress address =
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), fake.getLocalPort());

            final CompletableFuture<NettyStrandConnection> attempt =
                    AppFixture.completionOf(client.connect(address, Transport.webSocket("/strand/v1")));
            awaitNotNull(seen);
            softly.assertThatThrownBy(() -> attempt.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PreparationFailedException.class);

            final String request = seen.get();
            softly.assertThat(request).startsWith("GET /strand/v1 HTTP/1.1\r\n");
            softly.assertThat(request.toLowerCase(Locale.ROOT))
                    .contains("sec-websocket-protocol: strand\r\n")
                    .contains("host: " + address.getHostString().toLowerCase(Locale.ROOT) + ":" + fake.getLocalPort());
        }
        softly.assertAll();
    }
}
