package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Status;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettySaturationTest extends NettySaturationWork2 {
    static final class CapturingHandler extends Handler {
        final List<LogRecord> records = new CopyOnWriteArrayList<>();

        int recordCount() {
            return records.size();
        }

        @Override
        public void publish(final LogRecord record) {
            records.add(record);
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

    static final class HeldExecutor implements Executor {
        private final Queue<Runnable> held = new ArrayDeque<>();
        private final ReentrantLock lock = new ReentrantLock();

        @Override
        public void execute(final Runnable task) {
            lock.lock();
            try {
                held.add(task);
            } finally {
                lock.unlock();
            }
        }

        void runAll() {
            lock.lock();
            try {
                for (Runnable task = held.poll(); task != null; task = held.poll()) {
                    task.run();
                }
            } finally {
                lock.unlock();
            }
        }
    }

    @Test
    void aHandlerExceptionAnswersWithAnEmptyInternalResponseKeepsTheConnectionAndIsOnlyLoggedLocally()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> {
                    if (request.payload()[0] == ANSWER_BYTE) {
                        request.respond(Status.OK, bytes("answered"));
                    }
                    if (request.payload()[0] != IGNORE_BYTE) {
                        throw new IllegalStateException("secret-detail");
                    }
                    request.respond(Status.OK, bytes("fine"));
                })
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final CapturingHandler capture = new CapturingHandler();
        LOGGER.addHandler(capture);
        try {
            final RequestResult failed = clientFixture.result(
                    connection.request(Request.of(TYPE, bytes("a"))).result());
            final RequestResult alreadyAnswered = clientFixture.result(
                    connection.request(Request.of(TYPE, bytes("b"))).result());
            final RequestResult fine = clientFixture.result(
                    connection.request(Request.of(TYPE, bytes("g"))).result());

            softly.assertThat(failed.status()).isEqualTo(Status.INTERNAL);
            softly.assertThat(failed.certainty()).isEqualTo(Certainty.RESPONSE);
            softly.assertThat(failed.payload()).isEmpty();
            softly.assertThat(alreadyAnswered.status()).isEqualTo(Status.OK);
            softly.assertThat(alreadyAnswered.payload()).isEqualTo(bytes("answered"));
            softly.assertThat(fine.status()).isEqualTo(Status.OK);
            softly.assertThat(connection.closed().isDone()).isFalse();
            awaitTrue(() -> capture.recordCount() >= 2);
            softly.assertThat(capture.records).allSatisfy(record -> {
                softly.assertThat(record.getLevel()).isEqualTo(Level.WARNING);
                softly.assertThat(record.getThrown()).hasMessage(IllegalStateException.class.getName());
                softly.assertThat(record.getThrown()).hasStackTraceContaining("NettySaturationTest");
                softly.assertThat(record.getMessage()).doesNotContain("secret-detail");
                softly.assertThat(record.getThrown().toString()).doesNotContain("secret-detail");
            });
            awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        } finally {
            LOGGER.removeHandler(capture);
        }
        softly.assertAll();
    }

    @Test
    void anObservationSlotIsKeptUntilAnExecutorThatDoesNotRunItsTasksFinallyRunsThemAndTheResultStaysReadable()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture =
                closeables.track(new AppFixture.LimitSpec().observations(1, 64).plain());
        final NettyStrandServer server = acceptingServer(fixture)
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("q")));
        awaitTrue(() -> handle.result().isDone());
        final HeldExecutor held = new HeldExecutor();

        final Observation observation = handle.result().observe(result -> {}, held);
        final Observation rejected = handle.result().observe(result -> {});

        softly.assertThat(observation.isDone()).isFalse();
        softly.assertThat(connection.resourceUsage(Resource.OBSERVATIONS).current())
                .isEqualTo(1);
        softly.assertThat(rejected.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
        softly.assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
        held.runAll();
        softly.assertThat(observation.isDone()).isTrue();
        awaitTrue(() -> connection.resourceUsage(Resource.OBSERVATIONS).current() == 0);
        softly.assertThat(connection.resourceUsage(Resource.OBSERVATIONS).highWater())
                .isEqualTo(1);
        softly.assertThat(connection.resourceUsage(Resource.OBSERVATIONS).rejections())
                .isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void aSaturatedExecutorCannotRunOneConnectionHandlerOnTheEventLoopAndAnotherConnectionStillProgresses()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(
                new AppFixture.LimitSpec().connections(2).perConnection(2).plain());
        final AtomicBoolean runNextInline = new AtomicBoolean();
        final AtomicReference<String> inlineThread = new AtomicReference<>();
        final Executor saturated = task -> {
            if (Thread.currentThread().getName().startsWith("nioEventLoopGroup")
                    && runNextInline.compareAndSet(true, false)) {
                inlineThread.set(Thread.currentThread().getName());
                task.run();
            } else {
                fixture.executeOnAppExecutor(task);
            }
        };
        final List<String> handlerThreads = new CopyOnWriteArrayList<>();
        final NettyStrandServer server = acceptingServer(fixture)
                .executor(saturated)
                .handler(request -> {
                    handlerThreads.add(Thread.currentThread().getName());
                    request.respond(Status.OK, bytes("handled"));
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client =
                fixture.clientBuilder().executor(saturated).build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        final NettyStrandConnection second = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        runNextInline.set(true);
        final RequestResult firstResult = fixture.result(
                first.request(Request.of(TYPE, bytes(FIRST_PAYLOAD))).result());
        final RequestResult secondResult =
                fixture.result(second.request(Request.of(TYPE, bytes("second"))).result());

        softly.assertThat(inlineThread.get()).startsWith("nioEventLoopGroup");
        softly.assertThat(firstResult.status()).isNotEqualTo(Status.OK);
        softly.assertThat(secondResult.status()).isEqualTo(Status.OK);
        softly.assertThat(handlerThreads)
                .hasSize(1)
                .allSatisfy(name -> softly.assertThat(name).startsWith("app-executor-"));
        softly.assertAll();
    }

    @Test
    void thePerConnectionRequestCountIsEnforcedAndCountedWhileTheOwnerHasRoomToSpare()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture =
                closeables.track(new AppFixture.LimitSpec().perConnection(2).plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        connection.request(Request.of(TYPE, bytes("a")));
        connection.request(Request.of(TYPE, bytes("b")));
        final RequestResult third =
                fixture.result(connection.request(Request.of(TYPE, bytes("c"))).result());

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
        softly.assertAll();
    }

    @Test
    void thePerConnectionBytesAreEnforcedAndTheCountReservationTakenFirstIsReturned()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture =
                closeables.track(new AppFixture.LimitSpec().bodyBytes(10).plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final RequestResult rejected = fixture.result(
                connection.request(Request.of(TYPE, new byte[11])).result());

        softly.assertThat(rejected.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
        softly.assertThat(rejected.resource()).hasValue(Resource.OUTGOING_BYTES);
        softly.assertThat(connection.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                .isZero();
        softly.assertThat(connection.resourceUsage(Resource.OUTGOING_BYTES).current())
                .isZero();
        softly.assertThat(connection.resourceUsage(Resource.OUTGOING_BYTES).rejections())
                .isEqualTo(1);
        softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                .isZero();
        softly.assertAll();
    }

    @Test
    void anOwnerLimitTighterThanTheConnectionLimitRefusesAndTheConnectionShareTakenFirstIsReturned()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture.LimitSpec spec =
                new AppFixture.LimitSpec().connections(2).perConnection(4);
        spec.owner = 1;
        final AppFixture fixture = closeables.track(spec.plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        final NettyStrandConnection second = AppFixture.get(client.connect(AppFixture.loopback(listener)));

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
        softly.assertAll();
    }

    @Test
    void abortProgressesWhileTheHandlerSlotsAreHeldByHandlersThatNeverReturn()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().connectionHandlerTasks(1).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final CountDownLatch started = new CountDownLatch(1);
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> {
                    started.countDown();
                    await(hold);
                })
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle pending = connection.request(Request.of(TYPE, bytes(FIRST_PAYLOAD)));
        softly.assertThat(started.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();

        connection.abort();
        final Object notice = clientFixture.result(connection.closed());

        softly.assertThat(notice).isNotNull();
        softly.assertThat(pending.result().isDone()).isTrue();
        softly.assertThat(app.resourceUsage(Resource.HANDLER_TASKS).current()).isEqualTo(1);
        hold.countDown();
        awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        awaitTrue(() -> app.resourceUsage(Resource.INCOMING_BYTES).current() == 0);
        softly.assertAll();
    }
}
