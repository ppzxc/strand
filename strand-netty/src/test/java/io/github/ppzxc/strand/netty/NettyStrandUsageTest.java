package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class NettyStrandUsageTest {

    private static final String BODY_PAYLOAD = "body";

    private static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.netty");
    private final TrackedResources closeables = new TrackedResources();

    @FunctionalInterface
    private interface AwaitableResult<T> {
        T await() throws InterruptedException, ExecutionException, TimeoutException;
    }

    private static final class CapturingHandler extends Handler {
        private final List<LogRecord> records;

        CapturingHandler(final List<LogRecord> records) {
            super();
            this.records = records;
        }

        @Override
        public void publish(final LogRecord record) {
            if (isLoggable(record)) {
                records.add(record);
            }
        }

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        public void flush() {}

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        public void close() {}
    }

    @Test
    void awaitRestoresInterrupt() {
        final SoftAssertions softly = new SoftAssertions();
        Thread.interrupted();
        try {
            softly.assertThatThrownBy(() -> awaitResult(() -> {
                        throw new InterruptedException("test interruption");
                    }))
                    .isInstanceOf(IllegalStateException.class)
                    .hasCauseInstanceOf(InterruptedException.class);
            softly.assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        softly.assertAll();
    }

    private static <T> T awaitResult(final AwaitableResult<T> result) {
        try {
            return result.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<String> transports() {
        return Stream.of("tcp", "tls");
    }

    private static AppFixture fixture(final String transport) {
        return Objects.equals(transport, "tls") ? AppFixture.tls() : AppFixture.plain();
    }

    private static CredentialVerifier acceptAll(final String principal) {
        return credentials -> AuthenticationResult.accepted(principal);
    }

    private static RequestResult requestWhenReady(
            final AppFixture fixture, final NettyStrandConnection connection, final byte[] payload)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        RequestResult result =
                fixture.result(connection.request(Request.of(TYPE, payload)).result());
        while (result.status() == Status.UNAVAILABLE
                && result.certainty() == Certainty.NOT_PROCESSED
                && System.nanoTime() < limit) {
            Thread.sleep(10);
            result =
                    fixture.result(connection.request(Request.of(TYPE, payload)).result());
        }
        return result;
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private Listener listen(final NettyStrandServer server)
            throws InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        return listener;
    }

    private NettyStrandConnection connect(final NettyStrandClient client, final Listener listener)
            throws InterruptedException, ExecutionException, TimeoutException {
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        closeables.track(connection::abort);
        return connection;
    }

    @ParameterizedTest
    @MethodSource("transports")
    void bidirectionalRequestsAndResponsesWorkAfterPreparation(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(transport));
        final CompletableFuture<NettyStrandConnection> serverSide = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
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
        final NettyStrandClient client = fixture.clientBuilder()
                .handler(request -> {
                    reversed.complete(request.payload());
                    request.respond(Status.OK, bytes("ack"));
                })
                .build();

        final NettyStrandConnection connection = connect(client, listener);
        final RequestResult forward = requestWhenReady(fixture, connection, bytes("ping"));

        softly.assertThat(forward.status()).isEqualTo(Status.OK);
        softly.assertThat(forward.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(new String(forward.payload(), StandardCharsets.UTF_8)).isEqualTo("echo:ping");
        softly.assertThat(reversed.get(15, TimeUnit.SECONDS)).isEqualTo(bytes("reverse"));
        final NettyStrandConnection accepted = serverSide.get(15, TimeUnit.SECONDS);
        final RequestHandle reverseRequest = accepted.request(Request.of(TYPE, bytes("again")));
        final RequestResult backward = fixture.result(reverseRequest.result());
        softly.assertThat(backward.status()).isEqualTo(Status.OK);
        softly.assertThat(backward.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(new String(backward.payload(), StandardCharsets.UTF_8))
                .isEqualTo("ack");
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void connectSucceedsOnlyAfterTheAuthenticatedPeerAndHandlerAreReady(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(transport));
        final AtomicReference<Object> factoryPeer = new AtomicReference<>();
        final AtomicReference<List<String>> seenMechanism = new AtomicReference<>();
        final NettyStrandServer server = fixture.serverBuilder()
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
        final NettyStrandClient client = fixture.clientBuilder()
                .credentials(Credentials.of("BEARER", bytes("opaque")))
                .build();

        final NettyStrandConnection connection = connect(client, listener);

        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (factoryPeer.get() == null && System.nanoTime() < limit) {
            Thread.sleep(10);
        }
        softly.assertThat(factoryPeer.get()).isEqualTo("user-BEARER");
        softly.assertThat(seenMechanism.get()).containsExactly("BEARER", "opaque");
        softly.assertThat(connection.authenticatedPeer().remoteAddress()).isEqualTo(AppFixture.loopback(listener));
        softly.assertThat(requestWhenReady(fixture, connection, bytes("x")).status())
                .isEqualTo(Status.OK);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void incomingRequestExposesTypeExtensionsBodyConnectionAndEnded(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(transport));
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(acceptAll("p"))
                .handler(seen::complete)
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection = connect(fixture.clientBuilder().build(), listener);
        final Extensions extensions =
                Extensions.builder().idempotencyKey(bytes("key-1")).build();

        final RequestHandle handle =
                connection.request(Request.of(TYPE, bytes(BODY_PAYLOAD)).extensions(extensions));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

        softly.assertThat(request.type()).isEqualTo(TYPE);
        softly.assertThat(request.payload()).isEqualTo(bytes(BODY_PAYLOAD));
        final byte[] returnedPayload = request.payload();
        returnedPayload[0] = 'x';
        softly.assertThat(request.payload()).isEqualTo(bytes(BODY_PAYLOAD));
        softly.assertThat(request.extensions().get(3))
                .hasValueSatisfying(value -> softly.assertThat(value).isEqualTo(bytes("key-1")));
        softly.assertThat(request.connection()).isNotNull();
        softly.assertThat(request.ended().isDone()).isFalse();
        softly.assertThatThrownBy(() -> request.ended().resultNow()).isInstanceOf(IllegalStateException.class);
        final CompletableFuture<ResponseAcceptance> later = CompletableFuture.supplyAsync(() -> {
            return awaitResult(() -> fixture.result(request.respond(Status.OK, bytes("late"))));
        });
        softly.assertThat(later.get(15, TimeUnit.SECONDS).kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        softly.assertThat(fixture.result(handle.result()).payload()).isEqualTo(bytes("late"));
        softly.assertThat(fixture.result(request.ended()).isResponseAccepted()).isTrue();
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void onlyTheFirstResponseIsAcceptedAndTheRestReportWhy(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(transport));
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(acceptAll("p"))
                .handler(seen::complete)
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection = connect(fixture.clientBuilder().build(), listener);
        connection.request(Request.of(TYPE, bytes(BODY_PAYLOAD)));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

        final ResponseAcceptance first = fixture.result(request.respond(Status.OK, bytes("one")));
        final ResponseAcceptance second = fixture.result(request.respond(Status.OK, bytes("two")));

        softly.assertThat(first.kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        softly.assertThat(second.kind()).isIn(AcceptanceKind.ALREADY_RESPONDED, AcceptanceKind.REQUEST_ENDED);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void handlerExceptionAnswersEmptyInternalAndKeepsTheConnection(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(transport));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(acceptAll("p"))
                .handler(request -> {
                    if (request.payload().length == 0) {
                        throw new IllegalStateException("업무 오류 메시지는 상대에게 보이지 않는다");
                    }
                    request.respond(Status.OK, request.payload());
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection = connect(fixture.clientBuilder().build(), listener);

        final RequestResult failed =
                fixture.result(connection.request(Request.of(TYPE, new byte[0])).result());
        final RequestResult next =
                fixture.result(connection.request(Request.of(TYPE, bytes("ok"))).result());

        softly.assertThat(failed.status()).isEqualTo(Status.INTERNAL);
        softly.assertThat(failed.payload()).isEmpty();
        softly.assertThat(next.status()).isEqualTo(Status.OK);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void handlerFailureLogKeepsDiagnosticContextWithoutSensitiveValues(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final List<LogRecord> records = new CopyOnWriteArrayList<>();
        final Handler capture = new CapturingHandler(records);
        LOGGER.addHandler(capture);
        closeables.track(() -> LOGGER.removeHandler(capture));

        final AppFixture fixture = closeables.track(fixture(transport));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(acceptAll("p"))
                .handler(request -> {
                    throw new IllegalStateException("outer-secret", new IllegalArgumentException("inner-secret"));
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection = connect(fixture.clientBuilder().build(), listener);
        fixture.result(
                connection.request(Request.of(TYPE, bytes("body-secret"))).result());

        final LogRecord record = records.stream()
                .filter(value -> value.getMessage().startsWith("받은 요청 핸들러가 예외를 던졌다"))
                .findFirst()
                .orElseThrow(AssertionError::new);
        final String rendered = new SimpleFormatter().format(record);
        softly.assertThat(record.getLevel()).isEqualTo(Level.WARNING);
        softly.assertThat(record.getMessage()).contains("type=" + TYPE).doesNotContain("상대=", "body-secret");
        softly.assertThat(record.getThrown()).isNotNull();
        softly.assertThat(rendered)
                .contains("java.lang.IllegalStateException", "java.lang.IllegalArgumentException", "Caused by:")
                .contains("NettyStrandUsageTest", "diagnoseHandlerFailure")
                .doesNotContain(
                        "outer-secret",
                        "inner-secret",
                        "body-secret",
                        InetAddress.getLoopbackAddress().getHostAddress());
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void userCodeNeverRunsOnTheTransportThreadAndRunsOneAtATimePerConnection(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(transport));
        final List<String> threads = new CopyOnWriteArrayList<>();
        final List<Integer> overlap = new CopyOnWriteArrayList<>();
        final AtomicInteger running = new AtomicInteger();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> {
                    threads.add(Thread.currentThread().getName());
                    return AuthenticationResult.accepted("p");
                })
                .handlerFactory(connection -> {
                    threads.add(Thread.currentThread().getName());
                    return PreparedHandler.of(request -> {
                        overlap.add(running.incrementAndGet());
                        threads.add(Thread.currentThread().getName());
                        Thread.sleep(30);
                        running.decrementAndGet();
                        request.respond(Status.OK, new byte[0]);
                    });
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection = connect(fixture.clientBuilder().build(), listener);

        fixture.requestWhenServed(connection, Request.of(TYPE, new byte[0]));
        final RequestHandle[] handles = new RequestHandle[4];
        for (int i = 0; i < handles.length; i++) {
            handles[i] = connection.request(Request.of(TYPE, new byte[0]));
        }
        for (final RequestHandle handle : handles) {
            fixture.result(handle.result());
        }

        softly.assertThat(threads)
                .isNotEmpty()
                .allSatisfy(name -> softly.assertThat(name).startsWith("app-executor-"));
        softly.assertThat(overlap).containsOnly(1);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void closeThenAbortAndTheRetainedClosedResultReleaseEverythingTheConnectionOwned(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(transport));
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(acceptAll("p"))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, new byte[0]));
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = connect(client, listener);
        final NettyStrandConnection peer = accepted.get(15, TimeUnit.SECONDS);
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
        softly.assertThat(client.resourceUsage(Resource.TLS_CIPHERTEXT_BYTES).current())
                .isZero();
        softly.assertThat(client.resourceUsage(Resource.FRAME_ASSEMBLY_BYTES).current())
                .isZero();
        softly.assertThat(
                        connection.resourceUsage(Resource.FRAME_ASSEMBLY_BYTES).current())
                .isZero();
        connection.abort();
        softly.assertThat(fixture.poolIsShutdown()).isFalse();
        softly.assertThat(fixture.result(connection.closed())).isSameAs(notice);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void abortEndsTheConnectionImmediatelyAndThePeerSeesADisconnect(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(transport));
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(acceptAll("p"))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> {});
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection = connect(fixture.clientBuilder().build(), listener);
        final NettyStrandConnection peer = accepted.get(15, TimeUnit.SECONDS);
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
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void requestDeadlineStartsAtTheCallAndZeroExpiresImmediately(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(transport));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(acceptAll("p"))
                .handler(request -> {})
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection = connect(fixture.clientBuilder().build(), listener);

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
        softly.assertAll();
    }

    @Test
    void hugeRequestDeadlinesBehaveLikeNoDeadlineWithoutOverflow()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(fixture("tcp"));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(acceptAll("p"))
                .handler(request -> request.respond(Status.OK, bytes("ok")))
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection = connect(fixture.clientBuilder().build(), listener);

        final RequestResult seconds = fixture.result(connection
                .request(Request.of(TYPE, bytes("a")), RequestOptions.deadlineAfter(Duration.ofSeconds(Long.MAX_VALUE)))
                .result());
        final RequestResult nanos = fixture.result(connection
                .request(Request.of(TYPE, bytes("b")), RequestOptions.deadlineAfter(Duration.ofNanos(Long.MAX_VALUE)))
                .result());

        assertThat(new int[] {seconds.status(), nanos.status()}).containsOnly(Status.OK);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void cancelYieldsTheRetainedCancelledResultNotTheCancelCall(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(transport));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(acceptAll("p"))
                .handler(request -> {})
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection = connect(fixture.clientBuilder().build(), listener);
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("slow")));

        handle.cancel();
        handle.cancel();

        final RequestResult result = fixture.result(handle.result());
        softly.assertThat(result.status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(fixture.result(handle.result())).isSameAs(result);
        handle.cancel();
        softly.assertThat(fixture.result(handle.result())).isSameAs(result);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void outgoingRequestLimitRejectsLocallyAndReturnsTheReservations(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(transport));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(acceptAll("p"))
                .handler(request -> {})
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = connect(client, listener);
        final RequestHandle[] handles = new RequestHandle[8];
        for (int i = 0; i < handles.length; i++) {
            handles[i] = connection.request(Request.of(TYPE, bytes("held")));
        }

        final RequestResult rejected = fixture.result(
                connection.request(Request.of(TYPE, bytes("one too many"))).result());

        softly.assertThat(rejected.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
        softly.assertThat(rejected.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertThat(rejected.resource()).hasValue(Resource.OUTGOING_REQUESTS);
        softly.assertThat(connection.resourceUsage(Resource.OUTGOING_REQUESTS).rejections())
                .isEqualTo(1);
        for (final RequestHandle handle : handles) {
            handle.cancel();
        }
        for (final RequestHandle handle : handles) {
            fixture.result(handle.result());
        }
        softly.assertThat(connection.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                .isZero();
        softly.assertThat(connection.resourceUsage(Resource.OUTGOING_BYTES).current())
                .isZero();
        softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                .isZero();
        softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).highWater())
                .isEqualTo(8);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void clientWithoutAHandlerAnswersUnimplemented(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(fixture(transport));
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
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
