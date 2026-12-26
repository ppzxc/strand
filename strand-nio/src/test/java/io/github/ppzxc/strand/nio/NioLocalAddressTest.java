package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Resource;
import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class NioLocalAddressTest extends NioUsageFixture {
    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private static InetSocketAddress local(final int port) {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
    }

    @Test
    void theServerSeesTheConfiguredLocalAddressOnTheTargetThatSucceedsAfterAFailedOne()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
            final Listener listener = listen(acceptingServer(fixture)
                    .handlerFactory(connection -> {
                        accepted.complete(connection);
                        return PreparedHandler.of(request -> {});
                    })
                    .build());
            final InetSocketAddress local = local(freePort());
            final NioStrandClient client = fixture.clientBuilder()
                    .localAddress(local)
                    .resolver(host -> new InetAddress[] {
                        InetAddress.getByAddress(new byte[] {127, 0, 0, 2}), InetAddress.getLoopbackAddress()
                    })
                    .build();

            final NioStrandConnection connection =
                    AppFixtureSupport.get(client.connect(InetSocketAddress.createUnresolved(
                            "strand.invalid",
                            AppFixtureSupport.loopback(listener).getPort())));
            closeables.add(connection::abort);

            softly.assertThat(AppFixtureSupport.get(accepted).remoteAddress()).isEqualTo(local);
        }
        softly.assertAll();
    }

    @Test
    void aLocalAddressInUseFailsTheConnectionAtTheConnectionStage()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.plain();
                ServerSocket occupied = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Listener listener =
                    listen(acceptingServer(fixture).handler(request -> {}).build());
            final NioStrandClient client = fixture.clientBuilder()
                    .localAddress(local(occupied.getLocalPort()))
                    .build();

            final PreparationFailure failure = failureOf(
                    client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture());

            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
            softly.assertThat(failure.cause()).isInstanceOf(BindException.class);
            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        }
        softly.assertAll();
    }

    @Test
    void anUnresolvedLocalAddressIsRejected() {
        final InetSocketAddress unresolved = InetSocketAddress.createUnresolved("strand.invalid", 0);

        assertThatThrownBy(() -> NioStrandClient.builder().localAddress(unresolved))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("localAddress");
    }
}
