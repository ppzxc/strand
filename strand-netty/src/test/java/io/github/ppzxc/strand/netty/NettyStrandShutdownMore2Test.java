package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.Status;
import io.netty.util.concurrent.Future;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class NettyStrandShutdownMore2Test extends NettyStrandShutdownWork2 {
    @Test
    void anInterruptedSupervisorStillWaitsForTheRealEventsAndFinishes()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch handling = new CountDownLatch(1);
        final CompletableFuture<@Nullable Void> releaseHandler = new CompletableFuture<>();
        final NettyStrandServer server = server(serverFixture, Duration.ofSeconds(60), Duration.ofSeconds(120))
                .handler(request -> {
                    handling.countDown();
                    releaseHandler.get(60, TimeUnit.SECONDS);
                    request.respond(Status.OK, new byte[0]);
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection =
                connect(clientFixture.clientBuilder().build(), listener);
        clientFixture.requestWhenServed(connection, Request.of(TYPE, bytes(HELD_PAYLOAD)), true);
        softly.assertThat(handling.await(15, TimeUnit.SECONDS)).isTrue();
        final Set<Thread> before = supervisors();
        final Future<@Nullable Void> stopped = server.shutdown();
        final Set<Thread> started = supervisors();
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
}
