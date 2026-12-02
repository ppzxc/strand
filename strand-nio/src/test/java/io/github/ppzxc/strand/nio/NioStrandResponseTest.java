package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
class NioStrandResponseTest extends NioTestFixture {
    @Test
    void outgoingBytesBeyondTheOwnerLimitFailLocallyAndReturnTheCountReservation()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = new AppFixture.Builder()
                .owner(settings -> settings.outgoingBytes(10))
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
            softly.assertThat(rejected.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(rejected.resource()).hasValue(Resource.OUTGOING_BYTES);
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isZero();
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_BYTES).rejections())
                    .isEqualTo(1);
        }
        softly.assertAll();
    }

    @Test
    void aRequestLargerThanTheNegotiatedFrameSizeFailsLocallyWithoutSendingAnything()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final NioStrandServer server = acceptingServer(fixture)
                    .maxFrameSize(16_384)
                    .handler(r -> {})
                    .build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder().build();
            final NioStrandConnection connection =
                    AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));

            final RequestResult rejected = fixture.result(
                    connection.request(Request.of(TYPE, new byte[20_000])).result());

            softly.assertThat(rejected.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
            softly.assertThat(rejected.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(rejected.resource()).hasValue(Resource.PEER_FRAME_SIZE);
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isZero();
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_BYTES).current())
                    .isZero();
        }
        softly.assertAll();
    }

    @Test
    void aResponseWithoutEnoughReservationKeepsNeitherTheBodyNorTheRightToRespond()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = new AppFixture.Builder()
                .owner(settings -> settings.responseBytes(4))
                .plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
                final NioStrandServer app =
                        acceptingServer(server).handler(seen::complete).build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                final RequestHandle handle = connection.request(Request.of(TYPE, bytes("q")));
                final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

                final ResponseAcceptance tooBig = server.result(request.respond(Status.OK, bytes("12345")));
                final ResponseAcceptance retried = server.result(request.respond(Status.OK, bytes("1234")));
                final ResponseAcceptance again = server.result(request.respond(Status.OK, bytes("12")));

                softly.assertThat(tooBig.kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
                softly.assertThat(tooBig.resource()).hasValue(Resource.RESPONSE_BYTES);

                softly.assertThat(retried.kind()).isEqualTo(AcceptanceKind.ACCEPTED);
                softly.assertThat(again.kind()).isEqualTo(AcceptanceKind.ALREADY_RESPONDED);
                softly.assertThat(clientFixture.result(handle.result()).payload())
                        .isEqualTo(bytes("1234"));

                final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                while (app.resourceUsage(Resource.RESPONSE_BYTES).current() != 0 && System.nanoTime() < limit) {
                    TimeUnit.MILLISECONDS.sleep(5);
                }
                softly.assertThat(app.resourceUsage(Resource.RESPONSE_BYTES).current())
                        .isZero();
            }
        }
        softly.assertAll();
    }

    @Test
    void aResponseLargerThanThePeerFrameSizeIsReportedAndDoesNotConsumeTheRightToRespond()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
                final NioStrandServer app =
                        acceptingServer(server).handler(seen::complete).build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(clientFixture
                        .clientBuilder()
                        .maxFrameSize(16_384)
                        .build()
                        .connect(AppFixtureSupport.loopback(listener)));
                connection.request(Request.of(TYPE, bytes("q")));
                final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

                final ResponseAcceptance tooBig = server.result(request.respond(Status.OK, new byte[20_000]));
                final ResponseAcceptance small = server.result(request.respond(Status.OK, bytes("ok")));

                softly.assertThat(tooBig.kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
                softly.assertThat(tooBig.resource()).hasValue(Resource.PEER_FRAME_SIZE);
                softly.assertThat(small.kind()).isEqualTo(AcceptanceKind.ACCEPTED);
            }
        }
        softly.assertAll();
    }

    @Test
    void respondingToARequestThePeerAlreadyCancelledReportsRequestEnded()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final BlockingQueue<IncomingRequest> seen = new LinkedBlockingQueue<>();
                final NioStrandServer app =
                        acceptingServer(server).handler(seen::add).build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                final RequestHandle first = connection.request(Request.of(TYPE, bytes("first")));
                final IncomingRequest cancelled =
                        Objects.requireNonNull(seen.poll(15, TimeUnit.SECONDS), "first request was not received");
                first.cancel();

                connection.request(Request.of(TYPE, bytes("second")));
                Objects.requireNonNull(seen.poll(15, TimeUnit.SECONDS), "second request was not received");

                final ResponseAcceptance acceptance = server.result(cancelled.respond(Status.OK, bytes("late")));

                softly.assertThat(acceptance.kind()).isEqualTo(AcceptanceKind.REQUEST_ENDED);
                softly.assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).current())
                        .isEqualTo(1);
            }
        }
        softly.assertAll();
    }

    @Test
    void invalidStatusIsRejectedImmediately()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
            final NioStrandServer server =
                    acceptingServer(fixture).handler(seen::complete).build();
            final Listener listener = listen(server);
            final NioStrandConnection connection = AppFixtureSupport.get(
                    fixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
            connection.request(Request.of(TYPE, bytes("q")));
            final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

            softly.assertThatThrownBy(() -> request.respond(256, new byte[0]))
                    .isInstanceOf(IllegalArgumentException.class);
            softly.assertThatThrownBy(() -> request.respond(-1, new byte[0]))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        softly.assertAll();
    }
}
