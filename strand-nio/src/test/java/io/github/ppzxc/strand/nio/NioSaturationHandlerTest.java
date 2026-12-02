package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.UnnecessaryModifier")
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NioSaturationHandlerTest extends NioSaturationFixture {
    @Test
    void aSaturatedCallerRunsExecutorDoesNotRunTheHandlerOnTheTransportThread()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final AtomicInteger handled = new AtomicInteger();
                final NioStrandServer app = acceptingServer(server)
                        .handler(request -> {
                            handled.incrementAndGet();
                            request.respond(Status.OK, bytes("successResult"));
                        })
                        .build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                server.execution().runOnCaller();

                final RequestResult result = clientFixture.result(
                        connection.request(Request.of(TYPE, bytes("x"))).result());

                softly.assertThat(handled).hasValue(0);
                softly.assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
                softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
                softly.assertThat(connection.closed().isDone()).isFalse();
                softly.assertThat(
                                connection.resourceUsage(Resource.HANDLER_TASKS).current())
                        .isZero();
            }
        }
        softly.assertAll();
    }

    @Test
    void aHandlerExceptionAnswersWithAnEmptyInternalResponseKeepsTheConnectionAndIsOnlyLoggedLocally()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final NioStrandServer app = acceptingServer(server)
                        .handler(request -> {
                            if (request.payload()[0] == ACCEPTING_REQUEST) {
                                request.respond(Status.OK, bytes("answered"));
                            }
                            if (request.payload()[0] != IGNORED_REQUEST) {
                                throw new IllegalStateException("secret-detail");
                            }
                            request.respond(Status.OK, bytes("fine"));
                        })
                        .build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                final CapturingHandler capture = new CapturingHandler();
                LOGGER.addHandler(capture);
                try {
                    final RequestResult failed = clientFixture.result(
                            connection.request(Request.of(TYPE, bytes("a"))).result());
                    final RequestResult alreadyAnswered = clientFixture.result(
                            connection.request(Request.of(TYPE, bytes("b"))).result());
                    final RequestResult fine = clientFixture.result(
                            connection.request(Request.of(TYPE, bytes("g"))).result());

                    softly.assertThat(failed.status()).isEqualTo(Status.INTERNAL);
                    softly.assertThat(failed.certainty()).isEqualTo(Certainty.RESPONSE);
                    softly.assertThat(failed.payload()).isEmpty();

                    softly.assertThat(alreadyAnswered.status()).isEqualTo(Status.OK);
                    softly.assertThat(alreadyAnswered.payload()).isEqualTo(bytes("answered"));
                    softly.assertThat(fine.status()).isEqualTo(Status.OK);
                    softly.assertThat(connection.closed().isDone()).isFalse();
                    awaitTrue(() -> capture.recordCount() >= 2);
                    softly.assertThat(capture.records).allSatisfy(record -> {
                        softly.assertThat(record.getLevel()).isEqualTo(Level.WARNING);
                        softly.assertThat(record.getThrown()).hasMessage(IllegalStateException.class.getName());
                        softly.assertThat(record.getThrown()).hasStackTraceContaining("NioSaturationHandlerTest");
                        softly.assertThat(record.getMessage()).doesNotContain("secret-detail");
                        softly.assertThat(record.getThrown().toString()).doesNotContain("secret-detail");
                    });
                    awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
                } finally {
                    LOGGER.removeHandler(capture);
                }
            }
        }
        softly.assertAll();
    }

    @Test
    void cancelAndCloseProgressWhileRequestCountAndObservationLimitsAreFullAndTheDefaultCloseNoticeStillFits()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = new AppFixture.Builder()
                .connection(settings -> {
                    settings.limit(2);
                    settings.observations(1);
                })
                .owner(settings -> settings.observations(64))
                .plain()) {
            final NioStrandServer server =
                    acceptingServer(fixture).handler(r -> {}).build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder().build();
            final NioStrandConnection connection =
                    AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));
            final RequestHandle first = connection.request(Request.of(TYPE, bytes("a")));
            final RequestHandle second = connection.request(Request.of(TYPE, bytes("b")));
            final CountDownLatch release = new CountDownLatch(1);
            final Observation occupying = first.result().observe(result -> await(release), fixture.pool);

            final RequestResult countFull =
                    connection.request(Request.of(TYPE, bytes("c"))).result().resultNow();
            final Observation general = second.result().observe(result -> {});
            final CompletableFuture<CloseNotice> notice = new CompletableFuture<>();
            final Observation closeNotice = connection.closed().observe(notice::complete);
            final Observation closeObserver = connection.closed().observe(n -> {});

            softly.assertThat(countFull.resource()).hasValue(Resource.OUTGOING_REQUESTS);
            softly.assertThat(general.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);

            softly.assertThat(closeNotice.isDone()).isFalse();
            softly.assertThat(closeObserver.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
            softly.assertThat(connection.resourceUsage(Resource.OBSERVATIONS).current())
                    .isEqualTo(1);

            first.cancel();
            second.cancel();
            awaitTrue(() -> first.result().isDone() && second.result().isDone());
            connection.close();
            final CloseNotice closed = notice.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

            softly.assertThat(first.result().resultNow().status()).isEqualTo(Status.CANCELLED);
            softly.assertThat(second.result().resultNow().status()).isEqualTo(Status.CANCELLED);
            softly.assertThat(closed.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
            softly.assertThat(
                            connection.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isZero();
            softly.assertThat(
                            connection.resourceUsage(Resource.OUTGOING_REQUESTS).rejections())
                    .isEqualTo(1);
            softly.assertThat(occupying.isDone()).isFalse();
            release.countDown();
            awaitTrue(occupying::isDone);
            awaitTrue(() -> connection.resourceUsage(Resource.OBSERVATIONS).current() == 0);
        }
        softly.assertAll();
    }

    @Test
    void abortProgressesWhileTheHandlerSlotsAreHeldByHandlersThatNeverReturn()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = new AppFixture.Builder()
                .connection(settings -> settings.handlerTasks(1))
                .plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CountDownLatch hold = new CountDownLatch(1);
                final CountDownLatch started = new CountDownLatch(1);
                final NioStrandServer app = acceptingServer(server)
                        .handler(request -> {
                            started.countDown();
                            await(hold);
                        })
                        .build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                final RequestHandle pending = connection.request(Request.of(TYPE, bytes("first")));
                softly.assertThat(started.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                        .isTrue();

                connection.abort();
                final Object notice = clientFixture.result(connection.closed());

                softly.assertThat(notice).isNotNull();
                softly.assertThat(pending.result().isDone()).isTrue();
                softly.assertThat(app.resourceUsage(Resource.HANDLER_TASKS).current())
                        .isEqualTo(1);
                hold.countDown();
                awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
                awaitTrue(() -> app.resourceUsage(Resource.INCOMING_BYTES).current() == 0);
            }
        }
        softly.assertAll();
    }

    @Test
    void anObservationSlotIsKeptUntilAnExecutorThatDoesNotRunItsTasksFinallyRunsThemAndTheResultStaysReadable()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = new AppFixture.Builder()
                .connection(settings -> settings.observations(1))
                .owner(settings -> settings.observations(64))
                .plain()) {
            final NioStrandServer server = acceptingServer(fixture)
                    .handler(request -> request.respond(Status.OK, new byte[0]))
                    .build();
            final Listener listener = listen(server);
            final NioStrandConnection connection = AppFixtureSupport.get(
                    fixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
            final RequestHandle handle = connection.request(Request.of(TYPE, bytes("q")));
            awaitTrue(() -> handle.result().isDone());
            final HeldExecutor held = new HeldExecutor(Runnable::run);
            held.hold();

            final Observation observation = handle.result().observe(result -> {}, held);
            final Observation rejected = handle.result().observe(result -> {});

            softly.assertThat(observation.isDone()).isFalse();
            softly.assertThat(connection.resourceUsage(Resource.OBSERVATIONS).current())
                    .isEqualTo(1);
            softly.assertThat(rejected.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
            softly.assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
            held.runHeld();
            softly.assertThat(observation.isDone()).isTrue();
            awaitTrue(() -> connection.resourceUsage(Resource.OBSERVATIONS).current() == 0);
            softly.assertThat(connection.resourceUsage(Resource.OBSERVATIONS).highWater())
                    .isEqualTo(1);
            softly.assertThat(connection.resourceUsage(Resource.OBSERVATIONS).rejections())
                    .isEqualTo(1);
        }
        softly.assertAll();
    }
}
