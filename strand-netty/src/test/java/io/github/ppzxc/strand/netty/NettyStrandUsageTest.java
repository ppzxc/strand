package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class NettyStrandUsageTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @FunctionalInterface
    interface AwaitableResult<T> {
        T await() throws InterruptedException, ExecutionException, TimeoutException;
    }

    static final class CapturingHandler extends Handler {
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

        @Override
        public void flush() {}

        @Override
        public void close() {}
    }

    @ParameterizedTest
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void handlerFailureLogKeepsDiagnosticContextWithoutSensitiveValues(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final List<LogRecord> records = new CopyOnWriteArrayList<>();
        final Handler capture = new CapturingHandler(records);
        NettyStrandUsageSupport.LOGGER.addHandler(capture);
        closeables.track(() -> NettyStrandUsageSupport.LOGGER.removeHandler(capture));

        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(NettyStrandUsageSupport.acceptAll("p"))
                .handler(request -> FailingCallbacks.failWith(
                        new IllegalStateException("outer-secret", new IllegalArgumentException("inner-secret"))))
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, fixture.clientBuilder().build(), listener);
        fixture.result(connection
                .request(Request.of(TYPE, AppSupport.bytes("body-secret")))
                .result());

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

    @Test
    void awaitRestoresInterrupt() {
        final SoftAssertions softly = new SoftAssertions();
        NettyStrandUsageSupport.exerciseInterruptedAwait(softly);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void bidirectionalRequestsAndResponsesWorkAfterPreparation(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
        final CompletableFuture<NettyStrandConnection> serverSide = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(NettyStrandUsageSupport.acceptAll("alice"))
                .handlerFactory(connection -> {
                    serverSide.complete(connection);
                    return PreparedHandler.of(request -> {
                        request.respond(
                                Status.OK,
                                AppSupport.bytes("echo:" + new String(request.payload(), StandardCharsets.UTF_8)));
                        request.connection().request(Request.of(TYPE, AppSupport.bytes("reverse")));
                    });
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final CompletableFuture<byte[]> reversed = new CompletableFuture<>();
        final NettyStrandClient client = fixture.clientBuilder()
                .handler(request -> {
                    reversed.complete(request.payload());
                    request.respond(Status.OK, AppSupport.bytes("ack"));
                })
                .build();

        final NettyStrandConnection connection = AppSupport.connect(closeables, client, listener);
        final RequestResult forward =
                NettyStrandUsageSupport.requestWhenReady(fixture, connection, AppSupport.bytes("ping"));

        softly.assertThat(forward.status()).isEqualTo(Status.OK);
        softly.assertThat(forward.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(new String(forward.payload(), StandardCharsets.UTF_8)).isEqualTo("echo:ping");
        softly.assertThat(reversed.get(15, TimeUnit.SECONDS)).isEqualTo(AppSupport.bytes("reverse"));
        final NettyStrandConnection accepted = serverSide.get(15, TimeUnit.SECONDS);
        final RequestHandle reverseRequest = accepted.request(Request.of(TYPE, AppSupport.bytes("again")));
        final RequestResult backward = fixture.result(reverseRequest.result());
        softly.assertThat(backward.status()).isEqualTo(Status.OK);
        softly.assertThat(backward.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(new String(backward.payload(), StandardCharsets.UTF_8))
                .isEqualTo("ack");
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void incomingRequestExposesTypeExtensionsBodyConnectionAndEnded(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(NettyStrandUsageSupport.acceptAll("p"))
                .handler(seen::complete)
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, fixture.clientBuilder().build(), listener);
        final Extensions extensions =
                Extensions.builder().idempotencyKey(AppSupport.bytes("key-1")).build();

        final RequestHandle handle =
                connection.request(Request.of(TYPE, AppSupport.bytes(NettyStrandUsageSupport.BODY_PAYLOAD))
                        .extensions(extensions));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

        softly.assertThat(request.type()).isEqualTo(TYPE);
        softly.assertThat(request.payload()).isEqualTo(AppSupport.bytes(NettyStrandUsageSupport.BODY_PAYLOAD));
        final byte[] returnedPayload = request.payload();
        returnedPayload[0] = 'x';
        softly.assertThat(request.payload()).isEqualTo(AppSupport.bytes(NettyStrandUsageSupport.BODY_PAYLOAD));
        softly.assertThat(request.extensions().get(3))
                .hasValueSatisfying(value -> softly.assertThat(value).isEqualTo(AppSupport.bytes("key-1")));
        softly.assertThat(request.connection()).isNotNull();
        softly.assertThat(request.ended().isDone()).isFalse();
        softly.assertThatThrownBy(() -> request.ended().resultNow()).isInstanceOf(IllegalStateException.class);
        final CompletableFuture<ResponseAcceptance> later = CompletableFuture.supplyAsync(() -> {
            return NettyStrandUsageSupport.awaitResult(
                    () -> fixture.result(request.respond(Status.OK, AppSupport.bytes("late"))));
        });
        softly.assertThat(later.get(15, TimeUnit.SECONDS).kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        softly.assertThat(fixture.result(handle.result()).payload()).isEqualTo(AppSupport.bytes("late"));
        softly.assertThat(fixture.result(request.ended()).isResponseAccepted()).isTrue();
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void onlyTheFirstResponseIsAcceptedAndTheRestReportWhy(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(NettyStrandUsageSupport.acceptAll("p"))
                .handler(seen::complete)
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, fixture.clientBuilder().build(), listener);
        connection.request(Request.of(TYPE, AppSupport.bytes(NettyStrandUsageSupport.BODY_PAYLOAD)));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

        final ResponseAcceptance first = fixture.result(request.respond(Status.OK, AppSupport.bytes("one")));
        final ResponseAcceptance second = fixture.result(request.respond(Status.OK, AppSupport.bytes("two")));

        softly.assertThat(first.kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        softly.assertThat(second.kind()).isIn(AcceptanceKind.ALREADY_RESPONDED, AcceptanceKind.REQUEST_ENDED);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void handlerExceptionAnswersEmptyInternalAndKeepsTheConnection(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(NettyStrandUsageSupport.acceptAll("p"))
                .handler(NettyStrandUsageSupport::respondUnlessEmpty)
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, fixture.clientBuilder().build(), listener);

        final RequestResult failed =
                fixture.result(connection.request(Request.of(TYPE, new byte[0])).result());
        final RequestResult next = fixture.result(
                connection.request(Request.of(TYPE, AppSupport.bytes("ok"))).result());

        softly.assertThat(failed.status()).isEqualTo(Status.INTERNAL);
        softly.assertThat(failed.payload()).isEmpty();
        softly.assertThat(next.status()).isEqualTo(Status.OK);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void cancelYieldsTheRetainedCancelledResultNotTheCancelCall(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(NettyStrandUsageSupport.acceptAll("p"))
                .handler(request -> {})
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, fixture.clientBuilder().build(), listener);
        final RequestHandle handle = connection.request(Request.of(TYPE, AppSupport.bytes("slow")));

        handle.cancel();
        handle.cancel();

        final RequestResult result = fixture.result(handle.result());
        softly.assertThat(result.status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(fixture.result(handle.result())).isSameAs(result);
        handle.cancel();
        softly.assertThat(fixture.result(handle.result())).isSameAs(result);
        softly.assertAll();
    }
}
