package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.net.InetAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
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
class NioStrandHandlerTest extends NioUsageFixture {

    private static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.nio");

    private static final class CapturingHandler extends Handler {
        private final List<LogRecord> records;

        private CapturingHandler(final List<LogRecord> records) {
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
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason =
                        "This test handler has no buffered output to flush; comments on package-private test code are forbidden.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void flush() {}

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason =
                        "This test handler owns no external resources; comments on package-private test code are forbidden.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void close() {}
    }

    @ParameterizedTest
    @MethodSource("transports")
    void handlerExceptionAnswersEmptyInternalAndKeepsTheConnection(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = fixture(transport)) {
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(acceptAll("p"))
                    .handler(request -> {
                        if (request.payload().length == 0) {
                            throw new IllegalStateException("업무 오류 메시지는 상대에게 보이지 않는다");
                        }
                        request.respond(Status.OK, request.payload());
                    })
                    .build();
            final Listener listener = listen(server);
            final NioStrandConnection connection =
                    connect(fixture.clientBuilder().build(), listener);

            final RequestResult failed = fixture.result(
                    connection.request(Request.of(TYPE, new byte[0])).result());
            final RequestResult next = fixture.result(
                    connection.request(Request.of(TYPE, bytes("ok"))).result());

            softly.assertThat(failed.status()).isEqualTo(Status.INTERNAL);
            softly.assertThat(failed.payload()).isEmpty();
            softly.assertThat(next.status()).isEqualTo(Status.OK);
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void handlerFailureLogKeepsDiagnosticContextWithoutSensitiveValues(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final List<LogRecord> records = new CopyOnWriteArrayList<>();
        final Handler capture = new CapturingHandler(records);
        LOGGER.addHandler(capture);
        closeables.add(() -> LOGGER.removeHandler(capture));

        try (final AppFixture fixture = fixture(transport)) {
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(acceptAll("p"))
                    .handler(request -> {
                        throw new IllegalStateException("outer-secret", new IllegalArgumentException("inner-secret"));
                    })
                    .build();
            final Listener listener = listen(server);
            final NioStrandConnection connection =
                    connect(fixture.clientBuilder().build(), listener);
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
                    .contains("NioStrandHandlerTest", "diagnoseHandlerFailure")
                    .doesNotContain(
                            "outer-secret",
                            "inner-secret",
                            "body-secret",
                            InetAddress.getLoopbackAddress().getHostAddress());
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void userCodeNeverRunsOnTheTransportThreadAndRunsOneAtATimePerConnection(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = fixture(transport)) {
            final List<String> threads = new CopyOnWriteArrayList<>();
            final List<Integer> overlap = new CopyOnWriteArrayList<>();
            final AtomicInteger running = new AtomicInteger();
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(credentials -> {
                        threads.add(Thread.currentThread().getName());
                        return AuthenticationResult.accepted("p");
                    })
                    .handlerFactory(connection -> {
                        threads.add(Thread.currentThread().getName());
                        return PreparedHandler.of(request -> {
                            overlap.add(running.incrementAndGet());
                            threads.add(Thread.currentThread().getName());
                            TimeUnit.MILLISECONDS.sleep(30);
                            running.decrementAndGet();
                            request.respond(Status.OK, new byte[0]);
                        });
                    })
                    .build();
            final Listener listener = listen(server);
            final NioStrandConnection connection =
                    connect(fixture.clientBuilder().build(), listener);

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
        }
        softly.assertAll();
    }
}
