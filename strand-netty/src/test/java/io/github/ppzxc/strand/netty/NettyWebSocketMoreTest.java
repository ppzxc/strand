package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyWebSocketMoreTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void clientRequestsTheStrandSubprotocolPathAndHost()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        final AtomicReference<String> seen = new AtomicReference<>();
        try (ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Thread server = new Thread(
                    () -> {
                        NettyWebSocketHandshakeSupport.captureUpgradeRequest(fake, seen);
                    },
                    "fake-ws-server");
            server.setDaemon(true);
            server.start();
            final NettyStrandClient client = fixture.clientBuilder().build();
            final InetSocketAddress address =
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), fake.getLocalPort());

            final CompletableFuture<NettyStrandConnection> attempt =
                    AppSupport.completionOf(client.connect(address, Transport.webSocket("/strand/v1")));
            NettyWebSocketSupport.awaitNotNull(seen);
            softly.assertThatThrownBy(() -> attempt.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PreparationFailedException.class);

            final String request = Objects.requireNonNull(seen.get());
            softly.assertThat(request).startsWith("GET /strand/v1 HTTP/1.1\r\n");
            softly.assertThat(request.toLowerCase(Locale.ROOT))
                    .contains("sec-websocket-protocol: strand\r\n")
                    .contains("host: " + address.getHostString().toLowerCase(Locale.ROOT) + ":" + fake.getLocalPort());
        }
        softly.assertAll();
    }
}
