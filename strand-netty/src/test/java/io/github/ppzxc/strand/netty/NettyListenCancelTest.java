package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.TrackedResources;
import io.netty.util.concurrent.Future;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyListenCancelTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void aCancelledListenLeavesNoListenerBehind()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final CountDownLatch release = new CountDownLatch(1);
        final NettyStrandServer server =
                AppSupport.acceptingServer(fixture).handler(r -> {}).build();
        final InetSocketAddress address = freeAddress();

        fixture.loops().blockEventLoops(release);
        final Future<Listener> cancelled = server.listen(address);
        assertThat(cancelled.cancel(false)).isTrue();
        release.countDown();
        assertThat(fixture.loops().eventLoopProbe()).isEqualTo("alive");
        assertThat(fixture.loops().eventLoopProbe()).isEqualTo("alive");

        AppSupport.awaitTrue(() -> isFree(address));
    }

    private static boolean isFree(final InetSocketAddress address) {
        boolean free;
        try (ServerSocket socket = new ServerSocket()) {
            socket.bind(address);
            free = true;
        } catch (IOException e) {
            free = false;
        }
        return free;
    }

    private static InetSocketAddress freeAddress() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return new InetSocketAddress(InetAddress.getLoopbackAddress(), socket.getLocalPort());
        }
    }
}
