package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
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
class NioConnectionLifecycleTest extends NioUsageFixture {
    @ParameterizedTest
    @MethodSource("transports")
    void closeThenAbortAndTheRetainedClosedResultReleaseEverythingTheConnectionOwned(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = fixture(transport)) {
            final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(acceptAll("p"))
                    .handlerFactory(connection -> {
                        accepted.complete(connection);
                        return PreparedHandler.of(request -> request.respond(Status.OK, new byte[0]));
                    })
                    .build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder().build();
            final NioStrandConnection connection = connect(client, listener);
            final NioStrandConnection peer = accepted.get(15, TimeUnit.SECONDS);
            softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                    .isEqualTo(1);

            connection.close();
            connection.close();
            final CloseNotice notice = fixture.result(connection.closed());
            final CloseNotice peerNotice = fixture.result(peer.closed());

            softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
            softly.assertThat(notice.sender()).hasValue(CloseNotice.Sender.LOCAL);
            softly.assertThat(peerNotice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
            softly.assertThat(peerNotice.sender()).hasValue(CloseNotice.Sender.PEER);

            softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                    .isZero();
            softly.assertThat(
                            client.resourceUsage(Resource.TLS_CIPHERTEXT_BYTES).current())
                    .isZero();
            softly.assertThat(
                            client.resourceUsage(Resource.FRAME_ASSEMBLY_BYTES).current())
                    .isZero();
            softly.assertThat(connection
                            .resourceUsage(Resource.FRAME_ASSEMBLY_BYTES)
                            .current())
                    .isZero();

            connection.abort();
            softly.assertThat(fixture.execution().poolIsShutdown()).isFalse();
            softly.assertThat(fixture.result(connection.closed())).isSameAs(notice);
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void abortEndsTheConnectionImmediatelyAndThePeerSeesADisconnect(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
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
            final NioStrandConnection connection =
                    connect(fixture.clientBuilder().build(), listener);
            final NioStrandConnection peer = accepted.get(15, TimeUnit.SECONDS);
            final RequestHandle pendingRequest = connection.request(Request.of(TYPE, bytes("never answered")));

            connection.abort();

            final CloseNotice notice = fixture.result(connection.closed());
            softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
            softly.assertThat(fixture.result(peer.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);

            final RequestResult result = fixture.result(pendingRequest.result());
            softly.assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(result.certainty()).isIn(Certainty.UNKNOWN, Certainty.NOT_PROCESSED);

            final RequestResult afterEnd = fixture.result(
                    connection.request(Request.of(TYPE, bytes("late"))).result());
            softly.assertThat(afterEnd.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(afterEnd.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        }
        softly.assertAll();
    }
}
