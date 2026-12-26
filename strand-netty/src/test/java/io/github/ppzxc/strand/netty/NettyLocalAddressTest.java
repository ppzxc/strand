package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class NettyLocalAddressTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    final AppFixture fixture = closeables.track(AppFixture.plain());

    static Stream<Transport> transports() {
        return Stream.of(Transport.tcp(), Transport.webSocket());
    }

    @ParameterizedTest
    @MethodSource("transports")
    void theServerSeesTheConfiguredLocalAddressOnTheTargetThatSucceedsAfterAFailedOne(final Transport transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final Listener listener =
                listen(transport, AppSupport.acceptingServer(fixture).handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> {});
                }));
        final InetSocketAddress local = local(freePort());
        final NettyStrandClient client = fixture.clientBuilder()
                .localAddress(local)
                .resolver(host -> new InetAddress[] {
                    NettyConnectAttemptSupport.loopback(2), NettyConnectAttemptSupport.loopback(1)
                })
                .build();

        closeables.track(AppFixture.get(client.connect(
                InetSocketAddress.createUnresolved(
                        "strand.invalid", AppSupport.loopback(listener).getPort()),
                transport))::abort);

        softly.assertThat(AppFixture.get(accepted).remoteAddress()).isEqualTo(local);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void aLocalAddressInUseFailsTheConnectionAtTheConnectionStage(final Transport transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (ServerSocket occupied = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Listener listener =
                    listen(transport, AppSupport.acceptingServer(fixture).handler(request -> {}));
            final NettyStrandClient client = fixture.clientBuilder()
                    .localAddress(local(occupied.getLocalPort()))
                    .build();

            final PreparationFailure failure = NettyConnectAttemptSupport.failureOf(
                    client.connectAttempt(AppSupport.loopback(listener), transport));

            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
            softly.assertThat(failure.cause()).hasRootCauseInstanceOf(BindException.class);
            AppSupport.awaitTrue(
                    () -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        }
        softly.assertAll();
    }

    @Test
    void anUnresolvedLocalAddressIsRejected() {
        final InetSocketAddress unresolved = InetSocketAddress.createUnresolved("strand.invalid", 0);

        assertThatThrownBy(() -> NettyStrandClient.builder().localAddress(unresolved))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("localAddress");
    }

    private Listener listen(final Transport transport, final NettyStrandServer.Builder server)
            throws InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.build().listen(AppSupport.anyLoopback(), transport));
        closeables.track(listener::close);
        return listener;
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private static InetSocketAddress local(final int port) {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
    }
}
