package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class NioListenerErrorTest extends NioTestFixture {
    private static int readFromNewClient(final SocketAddress address) throws IOException {
        try (Socket client = new Socket()) {
            client.connect(address);
            client.setSoTimeout((int) TimeUnit.SECONDS.toMillis(5));
            return client.getInputStream().read();
        }
    }

    private static void failWhen(final boolean failing) {
        if (failing) {
            throw new OutOfMemoryError("unable to create native thread");
        }
    }

    @Test
    void anErrorWhileAdmittingAConnectionClosesItsSocketAndTheListenerKeepsAccepting()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.plain();
                ServerSocketChannel server = ServerSocketChannel.open()) {
            server.bind(AppFixtureSupport.anyLoopback());
            final AtomicInteger admissions = new AtomicInteger();
            final Listener listener = new Listener(
                    server,
                    server.getLocalAddress(),
                    accepted -> {
                        failWhen(admissions.getAndIncrement() == 0);
                        PassageFactory.closeQuietly(accepted);
                    },
                    new AcceptFailureNotice(task -> false, cause -> {}),
                    fixture.executor,
                    TimeUnit.SECONDS.toNanos(5));
            closeables.add(listener::close);

            softly.assertThat(readFromNewClient(server.getLocalAddress())).isEqualTo(-1);
            softly.assertThat(readFromNewClient(server.getLocalAddress())).isEqualTo(-1);

            softly.assertThat(admissions).hasValue(2);
            softly.assertThat(listener.closed().toCompletableFuture().isDone()).isFalse();
            softly.assertAll();
        }
    }

    @Test
    void anExecutorErrorWhileReportingADeniedConnectionLeavesTheListenerAccepting()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture server = AppFixtureFactory.plain(8, 8, 1);
                AppFixture clientFixture = AppFixtureFactory.plain()) {
            final AtomicBoolean failing = new AtomicBoolean();
            final Executor working = server.execution().application();
            final NioStrandServer app = server.serverBuilder()
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .executor(task -> {
                        failWhen(failing.get());
                        working.execute(task);
                    })
                    .handler(request -> request.respond(Status.OK, bytes("still")))
                    .build();
            final Listener listener = listen(app);
            final NioStrandClient client = clientFixture.clientBuilder().build();
            final NioStrandConnection first =
                    AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));
            clientFixture.requestWhenServed(first, Request.of(TYPE, bytes("q")));

            failing.set(true);
            softly.assertThat(readFromNewClient(AppFixtureSupport.loopback(listener)))
                    .isEqualTo(-1);
            failing.set(false);

            softly.assertThat(app.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                    .isEqualTo(1);
            softly.assertThat(clientFixture
                            .requestWhenServed(first, Request.of(TYPE, bytes("q")))
                            .status())
                    .isEqualTo(Status.OK);
            first.abort();
            awaitTrue(() -> app.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
            final NioStrandConnection next =
                    AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));
            closeables.add(next::abort);
            softly.assertThat(next.closed().isDone()).isFalse();
            softly.assertAll();
        }
    }
}
