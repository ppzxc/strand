package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
class NioSaturationConnectionTest extends NioSaturationFixture {
    @Test
    void thePerConnectionRequestCountIsEnforcedAndCountedWhileTheOwnerHasRoomToSpare()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = new AppFixture.Builder()
                .connection(settings -> settings.limit(2))
                .plain()) {
            final NioStrandServer server =
                    acceptingServer(fixture).handler(r -> {}).build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder().build();
            final NioStrandConnection connection =
                    AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));

            connection.request(Request.of(TYPE, bytes("a")));
            connection.request(Request.of(TYPE, bytes("b")));
            final RequestResult third = fixture.result(
                    connection.request(Request.of(TYPE, bytes("c"))).result());

            softly.assertThat(third.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
            softly.assertThat(third.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(third.resource()).hasValue(Resource.OUTGOING_REQUESTS);
            final ResourceUsage perConnection = connection.resourceUsage(Resource.OUTGOING_REQUESTS);
            softly.assertThat(perConnection.limit()).isEqualTo(2);
            softly.assertThat(perConnection.current()).isEqualTo(2);
            softly.assertThat(perConnection.highWater()).isEqualTo(2);
            softly.assertThat(perConnection.rejections()).isEqualTo(1);

            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isEqualTo(2);
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).rejections())
                    .isZero();
        }
        softly.assertAll();
    }

    @Test
    void thePerConnectionBytesAreEnforcedAndTheCountReservationTakenFirstIsReturned()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = new AppFixture.Builder()
                .owner(settings -> {
                    settings.inboundBytes(80);
                    settings.outgoingBytes(80);
                    settings.responseBytes(80);
                })
                .payload(settings -> settings.bodyBytes(10))
                .plain()) {
            final NioStrandServer server =
                    acceptingServer(fixture).handler(r -> {}).build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder().build();
            final NioStrandConnection connection =
                    AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));

            final RequestResult rejected = fixture.result(
                    connection.request(Request.of(TYPE, new byte[11])).result());

            softly.assertThat(rejected.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
            softly.assertThat(rejected.resource()).hasValue(Resource.OUTGOING_BYTES);
            softly.assertThat(
                            connection.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isZero();
            softly.assertThat(connection.resourceUsage(Resource.OUTGOING_BYTES).current())
                    .isZero();
            softly.assertThat(connection.resourceUsage(Resource.OUTGOING_BYTES).rejections())
                    .isEqualTo(1);
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isZero();
        }
        softly.assertAll();
    }

    @Test
    void anOwnerLimitTighterThanTheConnectionLimitRefusesAndTheConnectionShareTakenFirstIsReturned()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture.Builder spec = new AppFixture.Builder()
                .owner(settings -> settings.connectionCount(2))
                .connection(settings -> settings.limit(4));
        spec.owner(settings -> settings.limit(1));
        try (final AppFixture fixture = spec.plain()) {
            final NioStrandServer server =
                    acceptingServer(fixture).handler(r -> {}).build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder().build();
            final NioStrandConnection first =
                    AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));
            final NioStrandConnection second =
                    AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));

            first.request(Request.of(TYPE, bytes("a")));
            second.request(Request.of(TYPE, bytes("b")));
            final RequestResult refused =
                    fixture.result(first.request(Request.of(TYPE, bytes("c"))).result());

            softly.assertThat(refused.resource()).hasValue(Resource.OUTGOING_REQUESTS);
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).limit())
                    .isEqualTo(2);
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isEqualTo(2);
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).rejections())
                    .isEqualTo(1);

            softly.assertThat(first.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isEqualTo(1);
        }
        softly.assertAll();
    }

    @Test
    void aPerConnectionHandlerSlotShortageRefusesTheRequestAndReturnsTheCountAndBytesTakenFirst()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = new AppFixture.Builder()
                .connection(settings -> settings.handlerTasks(1))
                .plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CountDownLatch hold = new CountDownLatch(1);
                final CompletableFuture<NioStrandConnection> serverSide = new CompletableFuture<>();
                final NioStrandServer app = acceptingServer(server)
                        .handler(request -> {
                            serverSide.complete(request.connection());
                            hold.await();
                        })
                        .build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                connection.request(Request.of(TYPE, bytes("first")));
                final NioStrandConnection accepted = serverSide.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

                final RequestResult refused = clientFixture.result(
                        connection.request(Request.of(TYPE, bytes("second"))).result());
                hold.countDown();

                softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
                softly.assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
                softly.assertThat(accepted.resourceUsage(Resource.HANDLER_TASKS).rejections())
                        .isEqualTo(1);
                softly.assertThat(accepted.resourceUsage(Resource.HANDLER_TASKS).highWater())
                        .isEqualTo(1);
                softly.assertThat(app.resourceUsage(Resource.HANDLER_TASKS).rejections())
                        .isZero();

                softly.assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).current())
                        .isEqualTo(1);
                softly.assertThat(app.resourceUsage(Resource.INCOMING_BYTES).current())
                        .isEqualTo(bytes("first").length);
            }
        }
        softly.assertAll();
    }

    @Test
    void refusingManyRequestsForSelfSaturationNeverEndsTheConnectionAndLaterRequestsStillWork()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = new AppFixture.Builder()
                .owner(settings -> settings.inbound(1, 1 << 20))
                .plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CountDownLatch hold = new CountDownLatch(1);
                final BlockingQueue<IncomingRequest> seen = new LinkedBlockingQueue<>();
                final NioStrandServer app = acceptingServer(server)
                        .handler(request -> {
                            seen.add(request);
                            if (request.payload()[0] == HOLDING_REQUEST) {
                                hold.await();
                            } else {
                                request.respond(Status.OK, bytes("successResult"));
                            }
                        })
                        .build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                final RequestHandle occupying = connection.request(Request.of(TYPE, bytes("x")));
                softly.assertThat(seen.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                        .isNotNull();

                for (int i = 0; i < 5; i++) {
                    final RequestResult refused = clientFixture.result(
                            connection.request(Request.of(TYPE, bytes("y"))).result());
                    softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
                    softly.assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
                }
                softly.assertThat(connection.closed().isDone()).isFalse();
                hold.countDown();

                final IncomingRequest held = seen.poll(1, TimeUnit.SECONDS);
                softly.assertThat(held).isNull();
                occupying.cancel();
                awaitTrue(() -> app.resourceUsage(Resource.INCOMING_REQUESTS).current() == 0);
                final RequestResult successResult = clientFixture.result(
                        connection.request(Request.of(TYPE, bytes("z"))).result());

                softly.assertThat(successResult.status()).isEqualTo(Status.OK);
                softly.assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).rejections())
                        .isEqualTo(5);
                softly.assertThat(connection.closed().isDone()).isFalse();
            }
        }
        softly.assertAll();
    }
}
