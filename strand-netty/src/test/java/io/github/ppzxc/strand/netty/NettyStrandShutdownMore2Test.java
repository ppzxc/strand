package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.netty.util.concurrent.Future;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyStrandShutdownMore2Test {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void anInterruptedSupervisorStillWaitsForTheRealEventsAndFinishes()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch handling = new CountDownLatch(1);
        final CompletableFuture<@Nullable Void> releaseHandler = new CompletableFuture<>();
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ofSeconds(60), Duration.ofSeconds(120))
                .handler(request -> {
                    handling.countDown();
                    releaseHandler.get(60, TimeUnit.SECONDS);
                    request.respond(Status.OK, new byte[0]);
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, clientFixture.clientBuilder().build(), listener);
        AppFixtureResults.requestWhenServed(
                clientFixture,
                connection,
                Request.of(TYPE, AppSupport.bytes(NettyStrandShutdownSupport.HELD_PAYLOAD)),
                true);
        softly.assertThat(handling.await(15, TimeUnit.SECONDS)).isTrue();
        final Set<Thread> before = NettyStrandShutdownSupport.supervisors();
        final Future<@Nullable Void> stopped = server.shutdown();
        final Set<Thread> started = NettyStrandShutdownSupport.supervisors();
        started.removeAll(before);
        softly.assertThat(started).hasSize(1);
        final Thread supervisor = started.iterator().next();

        supervisor.interrupt();
        releaseHandler.complete(null);

        AppFixture.get(stopped);
        AppFixture.get(server.resourcesTerminated());
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        softly.assertAll();
    }

    @Test
    void aPeerAcceptedAfterShutdownAlreadyFailedItsPreparationNeverReachesTheHandlerFactory()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final SerialExecutor oneAtATime = new SerialExecutor(fixture.executor);
        final CountDownLatch verifying = new CountDownLatch(1);
        final CompletableFuture<@Nullable Void> releaseVerifier = new CompletableFuture<>();
        final AtomicInteger created = new AtomicInteger();
        final NettyStrandServer server = fixture.serverBuilder()
                .executor(oneAtATime)
                .shutdownGrace(Duration.ofSeconds(60))
                .shutdownDeadline(Duration.ofSeconds(120))
                .closeFinishDeadline(Duration.ofSeconds(60))
                .authenticate(credentials -> {
                    verifying.countDown();
                    releaseVerifier.get(60, TimeUnit.SECONDS);
                    return AuthenticationResult.accepted("p");
                })
                .handlerFactory(connection -> {
                    created.incrementAndGet();
                    return PreparedHandler.of(request -> {});
                })
                .build();
        final InetSocketAddress address = AppSupport.loopback(AppSupport.listen(closeables, server));
        final PeerLink peer = closeables.track(new PeerLink(
                Endpoint.client(EndpointConfig.defaults()), new Socket(address.getAddress(), address.getPort())));
        peer.run(endpoint -> {});
        softly.assertThat(verifying.await(15, TimeUnit.SECONDS)).isTrue();

        final Future<@Nullable Void> stopped = server.shutdown();
        AppSupport.awaitTrue(
                () -> server.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 0);
        releaseVerifier.complete(null);
        AppFixture.get(CompletableFuture.runAsync(() -> {}, oneAtATime));
        fixture.loops().settle();
        AppFixture.get(CompletableFuture.runAsync(() -> {}, oneAtATime));

        softly.assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .as("the verdict arrived while the connection was still open")
                .isEqualTo(1);
        softly.assertThat(created).hasValue(0);
        peer.close();
        AppFixture.get(stopped);
        softly.assertAll();
    }
}
