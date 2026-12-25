package io.github.ppzxc.strand.test.integration.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThatCode;

import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ClientLocalAddressTest {
    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void theServerSeesTheChosenLoopbackAddress(final RigKind kind) throws IOException {
        final InetAddress source = InetAddress.getByAddress(new byte[] {127, 0, 0, 2});
        assumeThatCode(() -> new ServerSocket(0, 1, source).close())
                .as("127.0.0.2가 없는 플랫폼")
                .doesNotThrowAnyException();
        final AppRig rig = closeables.track(kind.open());
        final CompletableFuture<AppTypes.AuthRequest> verified = new CompletableFuture<>();
        final AppTypes.Listener listener = AppWait.get(rig.server(new AppRig.ServerSetup().auth(request -> {
                    verified.complete(request);
                    return "peer";
                }))
                .listen());
        closeables.track(listener::close);

        final AppTypes.Client client =
                rig.client(new AppRig.ClientSetup().localAddress(new InetSocketAddress(source, 0)));
        closeables.track(AppWait.get(client.connect(listener.address()))::abort);

        assertThat(AppWait.get(verified).remoteAddress)
                .isInstanceOfSatisfying(
                        InetSocketAddress.class,
                        address -> assertThat(address.getAddress()).isEqualTo(source));
    }
}
