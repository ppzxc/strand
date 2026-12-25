package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Resource;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class NioRemainingTimeTest extends NioUsageFixture {
    private static final Request WITH_TIMEOUT = Request.of(TYPE, bytes("x"))
            .extensions(Extensions.builder().timeoutMillis(8_000).build());

    private final AtomicLong clock = new AtomicLong(System.nanoTime());
    private final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();

    private void advance(final Duration duration) {
        clock.addAndGet(duration.toNanos());
    }

    private IncomingRequest nextReceived() throws InterruptedException {
        final IncomingRequest request = received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).isNotNull();
        return request;
    }

    @Test
    void theRemainingTimeCountsDownFromReceiptAndStopsAtZero()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final CountDownLatch prepared = new CountDownLatch(1);
            final NioStrandConnection connection = connect(
                    fixture.clientBuilder().build(),
                    listen(acceptingServer(fixture)
                            .nanoClock(clock::get)
                            .handlerFactory(peer -> {
                                prepared.countDown();
                                return PreparedHandler.of(received::add);
                            })
                            .build()));
            AppFixtureSupport.awaitOrFail(prepared, AppFixture.WAIT_SECONDS, TimeUnit.SECONDS, "준비가 끝나지 않았다");
            connection.request(WITH_TIMEOUT);

            final IncomingRequest request = nextReceived();
            softly.assertThat(request.remainingTime()).contains(Duration.ofSeconds(8));
            advance(Duration.ofSeconds(3));
            softly.assertThat(request.remainingTime()).contains(Duration.ofSeconds(5));
            advance(Duration.ofSeconds(6));
            softly.assertThat(request.remainingTime()).contains(Duration.ZERO);
        }
        softly.assertAll();
    }

    @Test
    void aRequestHeldDuringPreparationCountsFromWhenItWasFirstReceived()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final CountDownLatch factoryEntered = new CountDownLatch(1);
            final CountDownLatch factoryRelease = new CountDownLatch(1);
            final NioStrandServer server = acceptingServer(fixture)
                    .nanoClock(clock::get)
                    .handlerFactory(peer -> {
                        factoryEntered.countDown();
                        factoryRelease.await();
                        return PreparedHandler.of(received::add);
                    })
                    .build();
            final NioStrandConnection connection =
                    connect(fixture.clientBuilder().build(), listen(server));
            AppFixtureSupport.awaitOrFail(factoryEntered, AppFixture.WAIT_SECONDS, TimeUnit.SECONDS, "팩터리가 시작하지 않았다");
            connection.request(WITH_TIMEOUT);
            awaitTrue(() -> server.resourceUsage(Resource.PREPARATION_BYTES).current() > 0);

            advance(Duration.ofSeconds(3));
            factoryRelease.countDown();

            assertThat(nextReceived().remainingTime()).contains(Duration.ofSeconds(5));
        }
    }

    @Test
    void aRequestWithoutATimeoutHasNoRemainingTime()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final NioStrandConnection connection = connect(
                    fixture.clientBuilder().build(),
                    listen(acceptingServer(fixture).handler(received::add).build()));

            connection.request(Request.of(TYPE, bytes("x")));

            assertThat(nextReceived().remainingTime()).isEmpty();
        }
    }
}
