package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings({"PMD.UnnecessaryModifier"})
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NioRequestControlTest extends NioUsageFixture {
    @ParameterizedTest
    @MethodSource("transports")
    void requestDeadlineStartsAtTheCallAndZeroExpiresImmediately(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = fixture(transport)) {
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(acceptAll("p"))
                    .handler(request -> {})
                    .build();
            final Listener listener = listen(server);
            final NioStrandConnection connection =
                    connect(fixture.clientBuilder().build(), listener);

            final RequestResult immediate = fixture.result(connection
                    .request(Request.of(TYPE, bytes("x")), RequestOptions.deadlineAfter(Duration.ZERO))
                    .result());
            final RequestResult timedOut = fixture.result(connection
                    .request(Request.of(TYPE, bytes("y")), RequestOptions.deadlineAfter(Duration.ofMillis(150)))
                    .result());

            softly.assertThat(immediate.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
            softly.assertThat(immediate.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(timedOut.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
            softly.assertThat(timedOut.certainty()).isEqualTo(Certainty.UNKNOWN);
            softly.assertThatThrownBy(() -> RequestOptions.deadlineAfter(Duration.ofMillis(-1)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void cancelYieldsTheRetainedCancelledResultNotTheCancelCall(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = fixture(transport)) {
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(acceptAll("p"))
                    .handler(request -> {})
                    .build();
            final Listener listener = listen(server);
            final NioStrandConnection connection =
                    connect(fixture.clientBuilder().build(), listener);
            final RequestHandle handle = connection.request(Request.of(TYPE, bytes("slow")));

            handle.cancel();
            handle.cancel();

            final RequestResult result = fixture.result(handle.result());
            softly.assertThat(result.status()).isEqualTo(Status.CANCELLED);
            softly.assertThat(fixture.result(handle.result())).isSameAs(result);

            handle.cancel();
            softly.assertThat(fixture.result(handle.result())).isSameAs(result);
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void outgoingRequestLimitRejectsLocallyAndReturnsTheReservations(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = fixture(transport)) {
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(acceptAll("p"))
                    .handler(request -> {})
                    .build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder().build();
            final NioStrandConnection connection = connect(client, listener);
            final RequestHandle[] handles = new RequestHandle[8];
            for (int i = 0; i < handles.length; i++) {
                handles[i] = connection.request(Request.of(TYPE, bytes("held")));
            }

            final RequestResult rejected = fixture.result(
                    connection.request(Request.of(TYPE, bytes("one too many"))).result());

            softly.assertThat(rejected.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
            softly.assertThat(rejected.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(rejected.resource()).hasValue(Resource.OUTGOING_REQUESTS);
            softly.assertThat(
                            connection.resourceUsage(Resource.OUTGOING_REQUESTS).rejections())
                    .isEqualTo(1);
            for (final RequestHandle handle : handles) {
                handle.cancel();
            }
            for (final RequestHandle handle : handles) {
                fixture.result(handle.result());
            }
            softly.assertThat(
                            connection.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isZero();
            softly.assertThat(connection.resourceUsage(Resource.OUTGOING_BYTES).current())
                    .isZero();
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isZero();
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).highWater())
                    .isEqualTo(8);
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void clientWithoutAHandlerAnswersUnimplemented(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(transport)) {
            final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(acceptAll("p"))
                    .handlerFactory(connection -> {
                        accepted.complete(connection);
                        return PreparedHandler.of(request -> {});
                    })
                    .build();
            final Listener listener = listen(server);
            connect(fixture.clientBuilder().build(), listener);

            final RequestResult result = fixture.result(accepted.get(15, TimeUnit.SECONDS)
                    .request(Request.of(TYPE, bytes("x")))
                    .result());

            assertThat(result.status()).isEqualTo(Status.UNIMPLEMENTED);
        }
    }
}
