package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;

import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class NioStrandObservationTest extends NioTestFixture {
    @Test
    void observationsThatCannotBeRegisteredFailWithoutChangingTheRetainedResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = new AppFixture.Builder()
                .connection(settings -> settings.observations(1))
                .owner(settings -> settings.observations(64))
                .plain()) {
            final NioStrandServer server =
                    acceptingServer(fixture).handler(request -> {}).build();
            final Listener listener = listen(server);
            final NioStrandConnection connection = AppFixtureSupport.get(
                    fixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
            final RequestHandle handle = connection.request(Request.of(TYPE, bytes("slow")));
            final CountDownLatch release = new CountDownLatch(1);
            final Observation first = handle.result().observe(result -> await(release));
            final Observation second = handle.result().observe(result -> {});

            softly.assertThat(second.isDone()).isTrue();
            softly.assertThat(second.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
            handle.cancel();

            awaitTrue(() -> handle.result().isDone());
            softly.assertThat(handle.result().resultNow().status()).isEqualTo(Status.CANCELLED);
            softly.assertThat(first.isDone()).isFalse();
            release.countDown();
            awaitTrue(first::isDone);
            softly.assertThat(first.failureNow()).isEmpty();
        }
        softly.assertAll();
    }

    @Test
    void aSlowObserverDelaysOnlyItselfBehindTheConnectionSerialLaneNeverTheResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final CountDownLatch handlerEntered = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
            final NioStrandServer server = acceptingServer(fixture)
                    .handlerFactory(connection -> {
                        accepted.complete(connection);
                        return PreparedHandler.of(request -> request.respond(Status.OK, new byte[0]));
                    })
                    .build();
            final Listener listener = listen(server);
            final NioStrandConnection connection = AppFixtureSupport.get(fixture.clientBuilder()
                    .handler(request -> {
                        handlerEntered.countDown();
                        release.await();
                        request.respond(Status.OK, new byte[0]);
                    })
                    .build()
                    .connect(AppFixtureSupport.loopback(listener)));

            accepted.get(15, TimeUnit.SECONDS).request(Request.of(TYPE, bytes("hold")));
            softly.assertThat(handlerEntered.await(15, TimeUnit.SECONDS)).isTrue();
            final AtomicInteger observed = new AtomicInteger();
            final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
            handle.result().observe(result -> observed.incrementAndGet());

            awaitTrue(() -> handle.result().isDone());

            softly.assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
            softly.assertThat(observed.get()).isZero();
            release.countDown();
            awaitTrue(() -> observed.get() == 1);
        }
        softly.assertAll();
    }

    @Test
    void whenTheAppExecutorRejectsEverythingAfterConnectResultsAreRetainedAndOnlyObservationsFail()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture server = AppFixtureFactory.plain()) {
            try (AppFixture clientFixture = AppFixtureFactory.plain()) {
                final NioStrandServer app = acceptingServer(server)
                        .handler(request -> request.respond(Status.OK, new byte[0]))
                        .build();
                final Listener listener = listen(app);
                final NioStrandClient client = clientFixture.clientBuilder().build();

                final NioStrandConnection connection =
                        AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));

                clientFixture.execution().rejectAll();
                final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
                awaitTrue(() -> handle.result().isDone());
                final Observation rejected = handle.result().observe(result -> {});

                softly.assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
                softly.assertThat(rejected.isDone()).isTrue();
                softly.assertThat(rejected.failureNow()).get().isInstanceOf(RejectedExecutionException.class);
                connection.abort();
                awaitTrue(() -> connection.closed().isDone());
                softly.assertThat(connection.closed().resultNow()).isNotNull();
            }
        }
        softly.assertAll();
    }

    @Test
    void anObservationRegisteredOnTheOnlyAppThreadRunsThereLaterAndDoesNotStopTheNextOnes()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final ExecutorService app = Executors.newSingleThreadExecutor();
            closeables.add(app::shutdownNow);
            final NioStrandServer server = acceptingServer(fixture)
                    .handler(request -> request.respond(Status.OK, new byte[0]))
                    .build();
            final NioStrandConnection connection = AppFixtureSupport.get(
                    fixture.clientBuilder().executor(app).build().connect(AppFixtureSupport.loopback(listen(server))));
            final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
            final AtomicInteger observed = new AtomicInteger();
            awaitTrue(() -> handle.result().isDone());

            app.submit(() -> handle.result().observe(result -> observed.incrementAndGet()))
                    .get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
            handle.result().observe(result -> observed.incrementAndGet());

            awaitTrue(() -> connection.resourceUsage(Resource.OBSERVATIONS).current() == 0);
            softly.assertThat(observed).hasValue(2);
        }
        softly.assertAll();
    }
}
