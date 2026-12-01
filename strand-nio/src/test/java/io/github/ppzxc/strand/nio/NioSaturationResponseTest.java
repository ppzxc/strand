package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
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
@SuppressWarnings("PMD.UnnecessaryModifier")
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NioSaturationResponseTest extends NioSaturationFixture {
    @Test
    void aRetryAfterAResourceShortageIsJudgedAsEndedBeforeAnyShortage()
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
                final IncomingRequest request = seen.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

                final ResponseAcceptance shortage = server.result(request.respond(Status.OK, bytes("12345")));
                handle.cancel();
                awaitTrue(() -> request.ended().isDone());
                final ResponseAcceptance retried = server.result(request.respond(Status.OK, bytes("12345")));

                softly.assertThat(shortage.kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
                softly.assertThat(shortage.resource()).hasValue(Resource.RESPONSE_BYTES);

                softly.assertThat(retried.kind()).isEqualTo(AcceptanceKind.REQUEST_ENDED);
                softly.assertThat(app.resourceUsage(Resource.RESPONSE_BYTES).current())
                        .isZero();
                softly.assertThat(app.resourceUsage(Resource.RESPONSE_BYTES).rejections())
                        .isEqualTo(1);
            }
        }
        softly.assertAll();
    }

    @Test
    void onlyOneResponseCommandWaitsPerRequestEvenWhenTheBodyIsEmptyAndReservesNothing()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        try (final EngineRig rig = EngineRigFactory.server(received::add)) {
            rig.controls().peerControl().request(EngineRig.TYPE, new byte[] {1});
            rig.controls().driver().settle();
            final IncomingRequest request = received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
            softly.assertThat(request).isNotNull();
            rig.controls().gateControl().close();

            final Result<ResponseAcceptance> first = request.respond(Status.OK, new byte[0]);
            final Result<ResponseAcceptance> second = request.respond(Status.OK, new byte[0]);

            softly.assertThat(first.isDone()).isFalse();
            softly.assertThat(second.isDone()).isTrue();
            softly.assertThat(second.resultNow().kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
            softly.assertThat(second.resultNow().resource()).hasValue(Resource.RESPONSE_BYTES);
            rig.controls().gateControl().open();
            awaitTrue(first::isDone);
            softly.assertThat(first.resultNow().kind()).isEqualTo(AcceptanceKind.ACCEPTED);
            softly.assertThat(
                            request.respond(Status.OK, new byte[0]).resultNow().kind())
                    .isEqualTo(AcceptanceKind.ALREADY_RESPONDED);
        }
        softly.assertAll();
    }
}
