package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyRemainingTimeTest {
    private static final Extensions EIGHT_SECONDS =
            Extensions.builder().timeoutMillis(8_000).build();

    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();

    @Test
    void theRemainingTimeCountsDownOnTheEngineClockAndStopsAtZero()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyEngineRig rig = closeables.track(NettyEngineRig.server(received::add, new NettyEngineRig.Tuning()));
        rig.peer().request(new byte[1], EIGHT_SECONDS.toWire());

        final IncomingRequest request = nextReceived();
        softly.assertThat(request.remainingTime()).contains(Duration.ofSeconds(8));
        rig.loop().advanceClock(Duration.ofSeconds(3));
        softly.assertThat(request.remainingTime()).contains(Duration.ofSeconds(5));
        rig.loop().advanceClock(Duration.ofSeconds(6));
        softly.assertThat(request.remainingTime()).contains(Duration.ZERO);
        softly.assertAll();
    }

    @Test
    void aRequestHeldDuringPreparationCountsFromWhenItWasFirstReceived()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final CountDownLatch factoryRelease = new CountDownLatch(1);
        final CompletableFuture<Optional<Duration>> remaining = new CompletableFuture<>();
        final NettyStrandServer server = AppSupport.acceptingServer(fixture)
                .handlerFactory(peer -> {
                    AppSupport.await(factoryRelease);
                    return PreparedHandler.of(request -> remaining.complete(request.remainingTime()));
                })
                .build();
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, fixture.clientBuilder().build(), AppSupport.listen(closeables, server));
        connection.request(Request.of(AppFixture.TYPE, new byte[1]).extensions(EIGHT_SECONDS));
        AppSupport.awaitTrue(
                () -> server.resourceUsage(Resource.PREPARATION_BYTES).current() > 0);

        TimeUnit.SECONDS.sleep(1);
        factoryRelease.countDown();

        assertThat(AppFixture.get(remaining))
                .hasValueSatisfying(left -> assertThat(left).isLessThanOrEqualTo(Duration.ofSeconds(7)));
    }

    @Test
    void aRequestWithoutATimeoutHasNoRemainingTime() throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final Listener listener = AppSupport.listen(
                closeables,
                AppSupport.acceptingServer(fixture).handler(received::add).build());
        AppSupport.connect(closeables, fixture.clientBuilder().build(), listener)
                .request(Request.of(AppFixture.TYPE, new byte[1]));

        assertThat(nextReceived().remainingTime()).isEmpty();
    }

    private IncomingRequest nextReceived() throws InterruptedException {
        final IncomingRequest request = received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).isNotNull();
        return request;
    }
}
