package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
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
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettySaturationTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    static final class CapturingHandler extends Handler implements AutoCloseable {
        final List<LogRecord> records = new CopyOnWriteArrayList<>();

        int recordCount() {
            return records.size();
        }

        @Override
        public void publish(final LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {}

        @Override
        public void close() {
            NettySaturationSupport.LOGGER.removeHandler(this);
        }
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

    private static void answerOrFail(final IncomingRequest request) {
        if (request.payload()[0] == NettySaturationSupport.ANSWER_BYTE) {
            request.respond(Status.OK, AppSupport.bytes("answered"));
        }
        if (request.payload()[0] != NettySaturationSupport.IGNORE_BYTE) {
            throw new IllegalStateException("secret-detail");
        }
        request.respond(Status.OK, AppSupport.bytes("fine"));
    }

    private static void runSaturated(
            final Runnable task,
            final AppFixture fixture,
            final AtomicBoolean runNextInline,
            final AtomicReference<String> inlineThread) {
        if (Thread.currentThread().getName().startsWith("nioEventLoopGroup")
                && runNextInline.compareAndSet(true, false)) {
            inlineThread.set(Thread.currentThread().getName());
            task.run();
        } else {
            fixture.applicationExecutor().execute(task);
        }
    }

    @Test
    void aHandlerExceptionAnswersWithAnEmptyInternalResponseKeepsTheConnectionAndIsOnlyLoggedLocally()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer app = AppSupport.acceptingServer(server)
                .handler(NettySaturationTest::answerOrFail)
                .build();
        final Listener listener = AppSupport.listen(closeables, app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppSupport.loopback(listener)));
        try (CapturingHandler capture = new CapturingHandler()) {
            NettySaturationSupport.LOGGER.addHandler(capture);
            final RequestResult failed = clientFixture.result(
                    connection.request(Request.of(TYPE, AppSupport.bytes("a"))).result());
            final RequestResult alreadyAnswered = clientFixture.result(
                    connection.request(Request.of(TYPE, AppSupport.bytes("b"))).result());
            final RequestResult fine = clientFixture.result(
                    connection.request(Request.of(TYPE, AppSupport.bytes("g"))).result());

            softly.assertThat(failed.status()).isEqualTo(Status.INTERNAL);
            softly.assertThat(failed.certainty()).isEqualTo(Certainty.RESPONSE);
            softly.assertThat(failed.payload()).isEmpty();
            softly.assertThat(alreadyAnswered.status()).isEqualTo(Status.OK);
            softly.assertThat(alreadyAnswered.payload()).isEqualTo(AppSupport.bytes("answered"));
            softly.assertThat(fine.status()).isEqualTo(Status.OK);
            softly.assertThat(connection.closed().isDone()).isFalse();
            NettySaturationSupport.awaitTrue(() -> capture.recordCount() >= 2);
            softly.assertThat(capture.records).allSatisfy(record -> {
                softly.assertThat(record.getLevel()).isEqualTo(Level.WARNING);
                softly.assertThat(record.getThrown()).hasMessage(IllegalStateException.class.getName());
                softly.assertThat(record.getThrown()).hasStackTraceContaining("NettySaturationTest");
                softly.assertThat(record.getMessage()).doesNotContain("secret-detail");
                softly.assertThat(record.getThrown().toString()).doesNotContain("secret-detail");
            });
            NettySaturationSupport.awaitTrue(
                    () -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        }
        softly.assertAll();
    }

    @Test
    void anObservationSlotIsKeptUntilAnExecutorThatDoesNotRunItsTasksFinallyRunsThemAndTheResultStaysReadable()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture =
                closeables.track(new AppFixture.LimitSpec().observations(1, 64).plain());
        final NettyStrandServer server = AppSupport.acceptingServer(fixture)
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppSupport.loopback(listener)));
        final RequestHandle handle = connection.request(Request.of(TYPE, AppSupport.bytes("q")));
        NettySaturationSupport.awaitTrue(() -> handle.result().isDone());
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
        NettySaturationSupport.awaitTrue(
                () -> connection.resourceUsage(Resource.OBSERVATIONS).current() == 0);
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
        final Executor saturated = task -> runSaturated(task, fixture, runNextInline, inlineThread);
        final List<String> handlerThreads = new CopyOnWriteArrayList<>();
        final NettyStrandServer server = AppSupport.acceptingServer(fixture)
                .executor(saturated)
                .handler(request -> {
                    handlerThreads.add(Thread.currentThread().getName());
                    request.respond(Status.OK, AppSupport.bytes("handled"));
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client =
                fixture.clientBuilder().executor(saturated).build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppSupport.loopback(listener)));
        final NettyStrandConnection second = AppFixture.get(client.connect(AppSupport.loopback(listener)));

        runNextInline.set(true);
        final RequestResult firstResult =
                fixture.result(first.request(Request.of(TYPE, AppSupport.bytes(NettySaturationSupport.FIRST_PAYLOAD)))
                        .result());
        final RequestResult secondResult = fixture.result(
                second.request(Request.of(TYPE, AppSupport.bytes("second"))).result());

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
                AppSupport.acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppSupport.loopback(listener)));

        connection.request(Request.of(TYPE, AppSupport.bytes("a")));
        connection.request(Request.of(TYPE, AppSupport.bytes("b")));
        final RequestResult third = fixture.result(
                connection.request(Request.of(TYPE, AppSupport.bytes("c"))).result());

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
                AppSupport.acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppSupport.loopback(listener)));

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
                AppSupport.acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppSupport.loopback(listener)));
        final NettyStrandConnection second = AppFixture.get(client.connect(AppSupport.loopback(listener)));

        first.request(Request.of(TYPE, AppSupport.bytes("a")));
        second.request(Request.of(TYPE, AppSupport.bytes("b")));
        final RequestResult refused = fixture.result(
                first.request(Request.of(TYPE, AppSupport.bytes("c"))).result());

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
        final NettyStrandServer app = AppSupport.acceptingServer(server)
                .handler(request -> {
                    started.countDown();
                    AppSupport.await(hold);
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppSupport.loopback(listener)));
        final RequestHandle pending =
                connection.request(Request.of(TYPE, AppSupport.bytes(NettySaturationSupport.FIRST_PAYLOAD)));
        softly.assertThat(started.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();

        connection.abort();
        final Object notice = clientFixture.result(connection.closed());

        softly.assertThat(notice).isNotNull();
        softly.assertThat(pending.result().isDone()).isTrue();
        softly.assertThat(app.resourceUsage(Resource.HANDLER_TASKS).current()).isEqualTo(1);
        hold.countDown();
        NettySaturationSupport.awaitTrue(
                () -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        NettySaturationSupport.awaitTrue(
                () -> app.resourceUsage(Resource.INCOMING_BYTES).current() == 0);
        softly.assertAll();
    }
}
