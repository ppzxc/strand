package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class NettyWebSocketAddressTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @ParameterizedTest
    @CsvSource({
        "/a%20b, /a%20b",
        "/tenant%2F1, /tenant%2F1",
        "/a%2520b, /a%2520b",
        "/a|b, /a%7Cb",
        "/100%, /100%25",
        "//a%zz, //a%25zz",
    })
    void anEscapedPathIsRequestedAsGiven(final String path, final String requested)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            assertThat(requestTo(fake, "localhost", path)).startsWith("GET " + requested + " HTTP/1.1\r\n");
        }
    }

    @ParameterizedTest
    @CsvSource({"strand-server, strand-server", "strand_server, strand_server", "::1, [::1]"})
    void theHostHeaderNamesTheAddressTheCallerGave(final String host, final String named)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final String authority = named + ":" + fake.getLocalPort();

            assertThat(requestTo(fake, host, "/s").split("\r\n", -1))
                    .contains("host: " + authority, "origin: http://" + authority);
        }
    }

    private String requestTo(final ServerSocket fake, final String host, final String path)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final AtomicReference<String> seen = new AtomicReference<>();
        final Thread server =
                new Thread(() -> NettyWebSocketHandshakeSupport.captureUpgradeRequest(fake, seen), "fake-ws-server");
        server.setDaemon(true);
        server.start();
        final NettyConnectAttempt attempt = fixture.clientBuilder()
                .resolver(name -> new InetAddress[] {InetAddress.getLoopbackAddress()})
                .build()
                .connectAttempt(
                        InetSocketAddress.createUnresolved(host, fake.getLocalPort()), Transport.webSocket(path));
        final PreparationFailure failure = NettyConnectAttemptSupport.failureOf(attempt);
        assertThat(seen).as(String.valueOf(failure)).doesNotHaveNullValue();
        return String.valueOf(seen.get());
    }
}
