package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings({"PMD.UnnecessaryModifier"})
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NioStrandReservationTest extends NioTestFixture {
    @Test
    void aFirstRequestSentRightAfterConnectingIsHeldUntilTheHandlerFactoryFinishes()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CountDownLatch factoryStarted = new CountDownLatch(1);
                final CountDownLatch release = new CountDownLatch(1);
                final NioStrandServer app = acceptingServer(server)
                        .handlerFactory(connection -> {
                            factoryStarted.countDown();
                            release.await();
                            return PreparedHandler.of(request -> request.respond(Status.OK, new byte[0]));
                        })
                        .build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                softly.assertThat(factoryStarted.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                        .isTrue();

                final RequestHandle handle = connection.request(Request.of(TYPE, bytes("a")));
                TimeUnit.MILLISECONDS.sleep(200);
                softly.assertThat(handle.result().isDone()).isFalse();
                release.countDown();

                softly.assertThat(clientFixture.result(handle.result()).status())
                        .isEqualTo(Status.OK);
            }
        }
        softly.assertAll();
    }

    @Test
    void aRequestHeldDuringPreparationIsRefusedAsNotProcessedWhenTheFactoryFails()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CountDownLatch release = new CountDownLatch(1);
                final NioStrandServer app = acceptingServer(server)
                        .handlerFactory(connection -> {
                            release.await();
                            throw new IllegalStateException("팩터리 실패");
                        })
                        .build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));

                final RequestHandle handle = connection.request(Request.of(TYPE, bytes("a")));
                TimeUnit.MILLISECONDS.sleep(200);
                release.countDown();
                final RequestResult result = clientFixture.result(handle.result());

                softly.assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
                softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            }
        }
        softly.assertAll();
    }

    @Test
    void receivedRequestsBeyondTheOwnerLimitAreRefusedBeforeAnyHandlerStarts()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = new AppFixture.Builder()
                .owner(settings -> settings.inbound(2, 1 << 20))
                .plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final AtomicInteger started = new AtomicInteger();
                final NioStrandServer app = acceptingServer(server)
                        .handler(request -> started.incrementAndGet())
                        .build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                connection.request(Request.of(TYPE, bytes("a")));
                connection.request(Request.of(TYPE, bytes("b")));
                awaitTrue(() -> started.get() == 2);

                final RequestResult refused = clientFixture.result(
                        connection.request(Request.of(TYPE, bytes("c"))).result());

                softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
                softly.assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
                softly.assertThat(started.get()).isEqualTo(2);
                softly.assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).rejections())
                        .isEqualTo(1);
                softly.assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).current())
                        .isEqualTo(2);
            }
        }
        softly.assertAll();
    }

    @Test
    void receivedBytesBeyondTheOwnerLimitAreRefusedAndTheCountReservationIsReturned()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = new AppFixture.Builder()
                .owner(settings -> settings.inbound(8, 4))
                .plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final NioStrandServer app = acceptingServer(server)
                        .handler(request -> request.respond(Status.OK, new byte[0]))
                        .build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));

                final RequestResult refused = clientFixture.result(
                        connection.request(Request.of(TYPE, bytes("12345"))).result());
                final RequestResult accepted = clientFixture.result(
                        connection.request(Request.of(TYPE, bytes("1234"))).result());

                softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
                softly.assertThat(accepted.status()).isEqualTo(Status.OK);
                softly.assertThat(app.resourceUsage(Resource.INCOMING_BYTES).rejections())
                        .isEqualTo(1);
                awaitTrue(() -> app.resourceUsage(Resource.INCOMING_REQUESTS).current() == 0
                        && app.resourceUsage(Resource.INCOMING_BYTES).current() == 0);
            }
        }
        softly.assertAll();
    }

    @Test
    void handlerTaskSlotsAreReservedBeforeTheHandlerStartsAndReturnedWhenItReturns()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = new AppFixture.Builder()
                .owner(settings -> settings.handlerTasks(1))
                .plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CountDownLatch hold = new CountDownLatch(1);
                final AtomicInteger started = new AtomicInteger();
                final NioStrandServer app = acceptingServer(server)
                        .handler(request -> {
                            started.incrementAndGet();
                            hold.await();
                            request.respond(Status.OK, new byte[0]);
                        })
                        .build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                final RequestHandle first = connection.request(Request.of(TYPE, bytes("a")));
                awaitTrue(() -> started.get() == 1);

                final RequestResult refused = clientFixture.result(
                        connection.request(Request.of(TYPE, bytes("b"))).result());
                hold.countDown();

                softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
                softly.assertThat(clientFixture.result(first.result()).status()).isEqualTo(Status.OK);
                awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
                softly.assertThat(app.resourceUsage(Resource.HANDLER_TASKS).rejections())
                        .isEqualTo(1);
            }
        }
        softly.assertAll();
    }

    @Test
    void anExecutorThatRejectsTheHandlerTaskRefusesTheRequestAndReturnsEveryReservation()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final AtomicInteger started = new AtomicInteger();
                final NioStrandServer app = acceptingServer(server)
                        .handler(request -> started.incrementAndGet())
                        .build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                server.execution().rejectAll();

                final RequestResult refused = clientFixture.result(
                        connection.request(Request.of(TYPE, bytes("a"))).result());

                softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
                softly.assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
                softly.assertThat(started.get()).isZero();
                awaitTrue(() -> app.resourceUsage(Resource.INCOMING_REQUESTS).current() == 0);
                softly.assertThat(app.resourceUsage(Resource.HANDLER_TASKS).current())
                        .isZero();
                softly.assertThat(app.resourceUsage(Resource.INCOMING_BYTES).current())
                        .isZero();
            }
        }
        softly.assertAll();
    }
}
