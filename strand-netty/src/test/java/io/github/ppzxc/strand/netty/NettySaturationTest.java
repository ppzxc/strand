package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettySaturationTest {

    private static final String FIRST_PAYLOAD = "first";
    private static final byte HOLD_BYTE = (byte) 'x';
    private static final byte ANSWER_BYTE = (byte) 'b';
    private static final byte IGNORE_BYTE = (byte) 'g';
    private static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.netty");

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    private Listener listen(final NettyStrandServer server)
            throws InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        return listener;
    }

    private static NettyStrandServer.Builder acceptingServer(final AppFixture fixture) {
        return fixture.serverBuilder().authenticate(c -> AuthenticationResult.accepted("p"));
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static void awaitTrue(final BooleanSupplier condition)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            Thread.sleep(5);
        }
    }

    private static void await(final CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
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
    void aPerConnectionHandlerSlotShortageRefusesTheRequestAndReturnsTheCountAndBytesTakenFirst()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().connectionHandlerTasks(1).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final CompletableFuture<NettyStrandConnection> serverSide = new CompletableFuture<>();
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> {
                    serverSide.complete(request.connection());
                    hold.await();
                })
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        connection.request(Request.of(TYPE, bytes(FIRST_PAYLOAD)));
        final NettyStrandConnection accepted = serverSide.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        final RequestResult refused = clientFixture.result(
                connection.request(Request.of(TYPE, bytes("second"))).result());
        hold.countDown();

        softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertThat(accepted.resourceUsage(Resource.HANDLER_TASKS).rejections())
                .isEqualTo(1);
        softly.assertThat(accepted.resourceUsage(Resource.HANDLER_TASKS).highWater())
                .isEqualTo(1);
        softly.assertThat(app.resourceUsage(Resource.HANDLER_TASKS).rejections())
                .isZero();
        softly.assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).current())
                .isEqualTo(1);
        softly.assertThat(app.resourceUsage(Resource.INCOMING_BYTES).current()).isEqualTo(bytes(FIRST_PAYLOAD).length);
        softly.assertAll();
    }

    @Test
    void refusingManyRequestsForSelfSaturationNeverEndsTheConnectionAndLaterRequestsStillWork()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().ownerIncoming(1, 1 << 20).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final BlockingQueue<IncomingRequest> seen = new LinkedBlockingQueue<>();
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> {
                    seen.add(request);
                    if (request.payload()[0] == HOLD_BYTE) {
                        hold.await();
                    } else {
                        request.respond(Status.OK, bytes("ok"));
                    }
                })
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle occupying = connection.request(Request.of(TYPE, bytes("x")));
        softly.assertThat(seen.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isNotNull();

        for (int i = 0; i < 5; i++) {
            final RequestResult refused = clientFixture.result(
                    connection.request(Request.of(TYPE, bytes("y"))).result());
            softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        }
        softly.assertThat(connection.closed().isDone()).isFalse();
        hold.countDown();
        final IncomingRequest held = seen.poll(1, TimeUnit.SECONDS);
        softly.assertThat(held).isNull();
        occupying.cancel();
        awaitTrue(() -> app.resourceUsage(Resource.INCOMING_REQUESTS).current() == 0);
        final RequestResult successfulResult = clientFixture.result(
                connection.request(Request.of(TYPE, bytes("z"))).result());

        softly.assertThat(successfulResult.status()).isEqualTo(Status.OK);
        softly.assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).rejections())
                .isEqualTo(5);
        softly.assertThat(connection.closed().isDone()).isFalse();
        softly.assertAll();
    }

    @Test
    void aRetryAfterAResourceShortageIsJudgedAsEndedBeforeAnyShortage()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().ownerResponseBytes(4).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandServer app =
                acceptingServer(server).handler(seen::complete).build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("q")));
        final IncomingRequest request = seen.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        final ResponseAcceptance shortage = server.result(request.respond(Status.OK, bytes("12345")));
        handle.cancel();
        awaitTrue(() -> request.ended().isDone());
        final ResponseAcceptance retried = server.result(request.respond(Status.OK, bytes("12345")));

        softly.assertThat(shortage.kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
        softly.assertThat(shortage.resource()).hasValue(Resource.RESPONSE_BYTES);
        softly.assertThat(retried.kind()).isEqualTo(AcceptanceKind.REQUEST_ENDED);
        softly.assertThat(app.resourceUsage(Resource.RESPONSE_BYTES).current()).isZero();
        softly.assertThat(app.resourceUsage(Resource.RESPONSE_BYTES).rejections())
                .isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void onlyOneResponseCommandWaitsPerRequestEvenWhenTheBodyIsEmptyAndReservesNothing()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        try (NettyServerRig rig = new NettyServerRig(received::add)) {
            rig.peerRequest(new byte[] {1});
            final IncomingRequest request = received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
            softly.assertThat(request).isNotNull();
            rig.closeGate();

            final Result<ResponseAcceptance> first = request.respond(Status.OK, new byte[0]);
            final Result<ResponseAcceptance> second = request.respond(Status.OK, new byte[0]);

            softly.assertThat(first.isDone()).isFalse();
            softly.assertThat(second.isDone()).isTrue();
            softly.assertThat(second.resultNow().kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
            softly.assertThat(second.resultNow().resource()).hasValue(Resource.RESPONSE_BYTES);
            rig.openGate();
            awaitTrue(first::isDone);
            softly.assertThat(first.resultNow().kind()).isEqualTo(AcceptanceKind.ACCEPTED);
            softly.assertThat(
                            request.respond(Status.OK, new byte[0]).resultNow().kind())
                    .isEqualTo(AcceptanceKind.ALREADY_RESPONDED);
        }
        softly.assertAll();
    }

    private static final class CapturingHandler extends Handler {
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
    void cancelAndCloseProgressWhileRequestCountAndObservationLimitsAreFullAndTheDefaultCloseNoticeStillFits()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(
                new AppFixture.LimitSpec().perConnection(2).observations(1, 64).plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        final RequestHandle first = connection.request(Request.of(TYPE, bytes("a")));
        final RequestHandle second = connection.request(Request.of(TYPE, bytes("b")));
        final CountDownLatch release = new CountDownLatch(1);
        final Observation occupying = first.result().observe(result -> await(release), fixture.pool);
        final RequestResult countFull =
                connection.request(Request.of(TYPE, bytes("c"))).result().resultNow();
        final Observation general = second.result().observe(result -> {});
        final CompletableFuture<CloseNotice> notice = new CompletableFuture<>();
        final Observation closeNotice = connection.closed().observe(notice::complete);
        final Observation closeObserver = connection.closed().observe(n -> {});

        softly.assertThat(countFull.resource()).hasValue(Resource.OUTGOING_REQUESTS);
        softly.assertThat(general.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
        softly.assertThat(closeNotice.isDone()).isFalse();
        softly.assertThat(closeObserver.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
        softly.assertThat(connection.resourceUsage(Resource.OBSERVATIONS).current())
                .isEqualTo(1);

        first.cancel();
        second.cancel();
        awaitTrue(() -> first.result().isDone() && second.result().isDone());
        connection.close();
        final CloseNotice closed = notice.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        softly.assertThat(first.result().resultNow().status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(second.result().resultNow().status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(closed.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(connection.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                .isZero();
        softly.assertThat(connection.resourceUsage(Resource.OUTGOING_REQUESTS).rejections())
                .isEqualTo(1);
        softly.assertThat(occupying.isDone()).isFalse();
        release.countDown();
        awaitTrue(occupying::isDone);
        awaitTrue(() -> connection.resourceUsage(Resource.OBSERVATIONS).current() == 0);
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

    private static final class HeldExecutor implements Executor {
        private final Queue<Runnable> held = new ArrayDeque<>();

        @Override
        public synchronized void execute(final Runnable task) {
            held.add(task);
        }

        synchronized void runAll() {
            for (Runnable task = held.poll(); task != null; task = held.poll()) {
                task.run();
            }
        }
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
}
