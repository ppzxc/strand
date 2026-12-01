package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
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
class NioStrandUsageTest extends NioUsageFixture {
    @ParameterizedTest
    @MethodSource("transports")
    void bidirectionalRequestsAndResponsesWorkAfterPreparation(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = fixture(transport)) {
            final CompletableFuture<NioStrandConnection> serverSide = new CompletableFuture<>();
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(acceptAll("alice"))
                    .handlerFactory(connection -> {
                        serverSide.complete(connection);
                        return PreparedHandler.of(request -> {
                            request.respond(
                                    Status.OK, bytes("echo:" + new String(request.payload(), StandardCharsets.UTF_8)));
                            request.connection().request(Request.of(TYPE, bytes("reverse")));
                        });
                    })
                    .build();
            final Listener listener = listen(server);
            final CompletableFuture<byte[]> reversed = new CompletableFuture<>();
            final NioStrandClient client = fixture.clientBuilder()
                    .handler(request -> {
                        reversed.complete(request.payload());
                        request.respond(Status.OK, bytes("ack"));
                    })
                    .build();

            final NioStrandConnection connection = connect(client, listener);
            final RequestResult forward = requestWhenReady(fixture, connection, bytes("ping"));

            softly.assertThat(forward.status()).isEqualTo(Status.OK);
            softly.assertThat(forward.certainty()).isEqualTo(Certainty.RESPONSE);
            softly.assertThat(new String(forward.payload(), StandardCharsets.UTF_8))
                    .isEqualTo("echo:ping");
            softly.assertThat(reversed.get(15, TimeUnit.SECONDS)).isEqualTo(bytes("reverse"));
            final NioStrandConnection accepted = serverSide.get(15, TimeUnit.SECONDS);
            final RequestHandle reverseRequest = accepted.request(Request.of(TYPE, bytes("again")));
            final RequestResult backward = fixture.result(reverseRequest.result());
            softly.assertThat(backward.status()).isEqualTo(Status.OK);
            softly.assertThat(backward.certainty()).isEqualTo(Certainty.RESPONSE);
            softly.assertThat(new String(backward.payload(), StandardCharsets.UTF_8))
                    .isEqualTo("ack");
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void connectSucceedsOnlyAfterTheAuthenticatedPeerAndHandlerAreReady(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = fixture(transport)) {
            final AtomicReference<Object> factoryPeer = new AtomicReference<>();
            final AtomicReference<List<String>> seenMechanism = new AtomicReference<>();
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(credentials -> {
                        seenMechanism.set(Arrays.asList(
                                credentials.mechanism(), new String(credentials.secret(), StandardCharsets.UTF_8)));
                        return AuthenticationResult.accepted("user-" + credentials.mechanism());
                    })
                    .handlerFactory(connection -> {
                        factoryPeer.set(connection.authenticatedPeer().principal());
                        return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                    })
                    .build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder()
                    .credentials(Credentials.of("BEARER", bytes("opaque")))
                    .build();

            final NioStrandConnection connection = connect(client, listener);

            final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
            while (factoryPeer.get() == null && System.nanoTime() < limit) {
                TimeUnit.MILLISECONDS.sleep(10);
            }
            softly.assertThat(factoryPeer.get()).isEqualTo("user-BEARER");
            softly.assertThat(seenMechanism.get()).containsExactly("BEARER", "opaque");
            softly.assertThat(connection.authenticatedPeer().remoteAddress())
                    .isEqualTo(AppFixtureSupport.loopback(listener));
            softly.assertThat(requestWhenReady(fixture, connection, bytes("x")).status())
                    .isEqualTo(Status.OK);
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void incomingRequestExposesTypeExtensionsBodyConnectionAndEnded(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = fixture(transport)) {
            final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(acceptAll("p"))
                    .handler(seen::complete)
                    .build();
            final Listener listener = listen(server);
            final NioStrandConnection connection =
                    connect(fixture.clientBuilder().build(), listener);
            final Extensions extensions =
                    Extensions.builder().idempotencyKey(bytes("key-1")).build();

            final RequestHandle handle =
                    connection.request(Request.of(TYPE, bytes(BODY)).extensions(extensions));
            final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

            softly.assertThat(request.type()).isEqualTo(TYPE);
            softly.assertThat(request.payload()).isEqualTo(bytes(BODY));
            final byte[] returnedPayload = request.payload();
            returnedPayload[0] = 'x';
            softly.assertThat(request.payload()).isEqualTo(bytes(BODY));
            softly.assertThat(request.extensions().get(3))
                    .hasValueSatisfying(value -> softly.assertThat(value).isEqualTo(bytes("key-1")));
            softly.assertThat(request.connection()).isNotNull();
            softly.assertThat(request.ended().isDone()).isFalse();
            softly.assertThatThrownBy(() -> request.ended().resultNow()).isInstanceOf(IllegalStateException.class);

            final CompletableFuture<ResponseAcceptance> later = CompletableFuture.supplyAsync(() -> {
                try {
                    return fixture.result(request.respond(Status.OK, bytes("late")));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                } catch (ExecutionException | TimeoutException e) {
                    throw new IllegalStateException(e);
                }
            });
            softly.assertThat(later.get(15, TimeUnit.SECONDS).kind()).isEqualTo(AcceptanceKind.ACCEPTED);
            softly.assertThat(fixture.result(handle.result()).payload()).isEqualTo(bytes("late"));
            softly.assertThat(fixture.result(request.ended()).isResponseAccepted())
                    .isTrue();
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void onlyTheFirstResponseIsAcceptedAndTheRestReportWhy(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = fixture(transport)) {
            final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(acceptAll("p"))
                    .handler(seen::complete)
                    .build();
            final Listener listener = listen(server);
            final NioStrandConnection connection =
                    connect(fixture.clientBuilder().build(), listener);
            connection.request(Request.of(TYPE, bytes(BODY)));
            final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

            final ResponseAcceptance first = fixture.result(request.respond(Status.OK, bytes("one")));
            final ResponseAcceptance second = fixture.result(request.respond(Status.OK, bytes("two")));

            softly.assertThat(first.kind()).isEqualTo(AcceptanceKind.ACCEPTED);
            softly.assertThat(second.kind()).isIn(AcceptanceKind.ALREADY_RESPONDED, AcceptanceKind.REQUEST_ENDED);
        }
        softly.assertAll();
    }
}
