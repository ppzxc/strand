package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Status;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class NettyStrandUsageTest {

    private static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.netty");

    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (final AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    static Stream<String> transports() {
        return Stream.of("tcp", "tls");
    }

    private AppFixture fixture(final String transport) throws Exception {
        final AppFixture fixture = transport.equals("tls") ? AppFixture.tls() : AppFixture.plain();
        closeables.add(fixture);
        return fixture;
    }

    private static CredentialVerifier acceptAll(final String principal) {
        return credentials -> AuthenticationResult.accepted(principal);
    }

    private static RequestResult requestWhenReady(
            final AppFixture fixture, final NettyStrandConnection connection, final byte[] payload) throws Exception {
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

    private Listener listen(final NettyStrandServer server) throws Exception {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.add(listener::close);
        return listener;
    }

    private NettyStrandConnection connect(final NettyStrandClient client, final Listener listener) throws Exception {
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        closeables.add(connection::abort);
        return connection;
    }

    @ParameterizedTest
    @MethodSource("transports")
    void bidirectionalRequestsAndResponsesWorkAfterPreparation(final String transport) throws Exception {
        final AppFixture fixture = fixture(transport);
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

        assertThat(forward.status()).isEqualTo(Status.OK);
        assertThat(forward.certainty()).isEqualTo(Certainty.RESPONSE);
        assertThat(new String(forward.payload(), StandardCharsets.UTF_8)).isEqualTo("echo:ping");
        assertThat(reversed.get(15, TimeUnit.SECONDS)).isEqualTo(bytes("reverse"));
        final NettyStrandConnection accepted = serverSide.get(15, TimeUnit.SECONDS);
        final RequestHandle reverseRequest = accepted.request(Request.of(TYPE, bytes("again")));
        final RequestResult backward = fixture.result(reverseRequest.result());
        assertThat(backward.status()).isEqualTo(Status.OK);
        assertThat(backward.certainty()).isEqualTo(Certainty.RESPONSE);
        assertThat(new String(backward.payload(), StandardCharsets.UTF_8)).isEqualTo("ack");
    }

    @ParameterizedTest
    @MethodSource("transports")
    void connectSucceedsOnlyAfterTheAuthenticatedPeerAndHandlerAreReady(final String transport) throws Exception {
        final AppFixture fixture = fixture(transport);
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
        assertThat(factoryPeer.get()).isEqualTo("user-BEARER");
        assertThat(seenMechanism.get()).containsExactly("BEARER", "opaque");
        assertThat(connection.authenticatedPeer().remoteAddress()).isEqualTo(AppFixture.loopback(listener));
        assertThat(requestWhenReady(fixture, connection, bytes("x")).status()).isEqualTo(Status.OK);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void incomingRequestExposesTypeExtensionsBodyConnectionAndEnded(final String transport) throws Exception {
        final AppFixture fixture = fixture(transport);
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
                connection.request(Request.of(TYPE, bytes("body")).extensions(extensions));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

        assertThat(request.type()).isEqualTo(TYPE);
        assertThat(request.payload()).isEqualTo(bytes("body"));
        final byte[] returnedPayload = request.payload();
        returnedPayload[0] = 'x';
        assertThat(request.payload()).isEqualTo(bytes("body"));
        assertThat(request.extensions().get(3))
                .hasValueSatisfying(value -> assertThat(value).isEqualTo(bytes("key-1")));
        assertThat(request.connection()).isNotNull();
        assertThat(request.ended().isDone()).isFalse();
        assertThatThrownBy(() -> request.ended().resultNow()).isInstanceOf(IllegalStateException.class);
        final CompletableFuture<ResponseAcceptance> later = CompletableFuture.supplyAsync(() -> {
            try {
                return fixture.result(request.respond(Status.OK, bytes("late")));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(later.get(15, TimeUnit.SECONDS).kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        assertThat(fixture.result(handle.result()).payload()).isEqualTo(bytes("late"));
        assertThat(fixture.result(request.ended()).isResponseAccepted()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void onlyTheFirstResponseIsAcceptedAndTheRestReportWhy(final String transport) throws Exception {
        final AppFixture fixture = fixture(transport);
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(acceptAll("p"))
                .handler(seen::complete)
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection = connect(fixture.clientBuilder().build(), listener);
        connection.request(Request.of(TYPE, bytes("body")));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

        final ResponseAcceptance first = fixture.result(request.respond(Status.OK, bytes("one")));
        final ResponseAcceptance second = fixture.result(request.respond(Status.OK, bytes("two")));

        assertThat(first.kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        assertThat(second.kind()).isIn(AcceptanceKind.ALREADY_RESPONDED, AcceptanceKind.REQUEST_ENDED);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void handlerExceptionAnswersEmptyInternalAndKeepsTheConnection(final String transport) throws Exception {
        final AppFixture fixture = fixture(transport);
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

        assertThat(failed.status()).isEqualTo(Status.INTERNAL);
        assertThat(failed.payload()).isEmpty();
        assertThat(next.status()).isEqualTo(Status.OK);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void handlerFailureLogKeepsDiagnosticContextWithoutSensitiveValues(final String transport) throws Exception {
        final List<LogRecord> records = new CopyOnWriteArrayList<>();
        final Handler capture = new Handler() {
            @Override
            public void publish(final LogRecord record) {
                if (isLoggable(record)) {
                    records.add(record);
                }
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        LOGGER.addHandler(capture);
        closeables.add(() -> LOGGER.removeHandler(capture));

        final AppFixture fixture = fixture(transport);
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
        assertThat(record.getLevel()).isEqualTo(Level.WARNING);
        assertThat(record.getMessage()).contains("type=" + TYPE).doesNotContain("상대=", "body-secret");
        assertThat(record.getThrown()).isNotNull();
        assertThat(rendered)
                .contains("java.lang.IllegalStateException", "java.lang.IllegalArgumentException", "Caused by:")
                .contains("NettyStrandUsageTest", "diagnoseHandlerFailure")
                .doesNotContain("outer-secret", "inner-secret", "body-secret", "127.0.0.1");
    }

    @ParameterizedTest
    @MethodSource("transports")
    void userCodeNeverRunsOnTheTransportThreadAndRunsOneAtATimePerConnection(final String transport) throws Exception {
        final AppFixture fixture = fixture(transport);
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

        assertThat(threads).isNotEmpty().allSatisfy(name -> assertThat(name).startsWith("app-executor-"));
        assertThat(overlap).containsOnly(1);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void closeThenAbortAndTheRetainedClosedResultReleaseEverythingTheConnectionOwned(final String transport)
            throws Exception {
        final AppFixture fixture = fixture(transport);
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
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isEqualTo(1);

        connection.close();
        connection.close();
        final CloseNotice notice = fixture.result(connection.closed());
        final CloseNotice peerNotice = fixture.result(peer.closed());

        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(notice.sender()).hasValue(CloseNotice.Sender.LOCAL);
        assertThat(peerNotice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(peerNotice.sender()).hasValue(CloseNotice.Sender.PEER);
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        assertThat(client.resourceUsage(Resource.TLS_CIPHERTEXT_BYTES).current())
                .isZero();
        assertThat(client.resourceUsage(Resource.FRAME_ASSEMBLY_BYTES).current())
                .isZero();
        assertThat(connection.resourceUsage(Resource.FRAME_ASSEMBLY_BYTES).current())
                .isZero();
        connection.abort();
        assertThat(fixture.pool.isShutdown()).isFalse();
        assertThat(fixture.result(connection.closed())).isSameAs(notice);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void abortEndsTheConnectionImmediatelyAndThePeerSeesADisconnect(final String transport) throws Exception {
        final AppFixture fixture = fixture(transport);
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
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(fixture.result(peer.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        final RequestResult result = fixture.result(pendingRequest.result());
        assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(result.certainty()).isIn(Certainty.UNKNOWN, Certainty.NOT_PROCESSED);
        final RequestResult afterEnd = fixture.result(
                connection.request(Request.of(TYPE, bytes("late"))).result());
        assertThat(afterEnd.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(afterEnd.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void requestDeadlineStartsAtTheCallAndZeroExpiresImmediately(final String transport) throws Exception {
        final AppFixture fixture = fixture(transport);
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

        assertThat(immediate.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        assertThat(immediate.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        assertThat(timedOut.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        assertThat(timedOut.certainty()).isEqualTo(Certainty.UNKNOWN);
        assertThatThrownBy(() -> RequestOptions.deadlineAfter(Duration.ofMillis(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void cancelYieldsTheRetainedCancelledResultNotTheCancelCall(final String transport) throws Exception {
        final AppFixture fixture = fixture(transport);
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
        assertThat(result.status()).isEqualTo(Status.CANCELLED);
        assertThat(fixture.result(handle.result())).isSameAs(result);
        handle.cancel();
        assertThat(fixture.result(handle.result())).isSameAs(result);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void outgoingRequestLimitRejectsLocallyAndReturnsTheReservations(final String transport) throws Exception {
        final AppFixture fixture = fixture(transport);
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

        assertThat(rejected.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
        assertThat(rejected.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        assertThat(rejected.resource()).hasValue(Resource.OUTGOING_REQUESTS);
        assertThat(connection.resourceUsage(Resource.OUTGOING_REQUESTS).rejections())
                .isEqualTo(1);
        for (final RequestHandle handle : handles) {
            handle.cancel();
        }
        for (final RequestHandle handle : handles) {
            fixture.result(handle.result());
        }
        assertThat(connection.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                .isZero();
        assertThat(connection.resourceUsage(Resource.OUTGOING_BYTES).current()).isZero();
        assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current()).isZero();
        assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).highWater()).isEqualTo(8);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void clientWithoutAHandlerAnswersUnimplemented(final String transport) throws Exception {
        final AppFixture fixture = fixture(transport);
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
