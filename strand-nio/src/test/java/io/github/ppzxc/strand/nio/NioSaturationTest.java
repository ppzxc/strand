package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class NioSaturationTest {
    private static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.nio");

    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (final AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private AppFixture track(final AppFixture fixture) {
        closeables.add(fixture);
        return fixture;
    }

    private Listener listen(final NioStrandServer server) throws Exception {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.add(listener::close);
        return listener;
    }

    private static NioStrandServer.Builder acceptingServer(final AppFixture fixture) {
        return fixture.serverBuilder().authenticate(c -> AuthenticationResult.accepted("p"));
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static void awaitTrue(final BooleanSupplier condition) throws Exception {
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
    void thePerConnectionRequestCountIsEnforcedAndCountedWhileTheOwnerHasRoomToSpare() throws Exception {
        final AppFixture fixture = track(new AppFixture.Spec().perConnection(2).plain());
        final NioStrandServer server = acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = listen(server);
        final NioStrandClient client = fixture.clientBuilder().build();
        final NioStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        connection.request(Request.of(TYPE, bytes("a")));
        connection.request(Request.of(TYPE, bytes("b")));
        final RequestResult third =
                fixture.result(connection.request(Request.of(TYPE, bytes("c"))).result());

        assertThat(third.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
        assertThat(third.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        assertThat(third.resource()).hasValue(Resource.OUTGOING_REQUESTS);
        final ResourceUsage perConnection = connection.resourceUsage(Resource.OUTGOING_REQUESTS);
        assertThat(perConnection.limit()).isEqualTo(2);
        assertThat(perConnection.current()).isEqualTo(2);
        assertThat(perConnection.highWater()).isEqualTo(2);
        assertThat(perConnection.rejections()).isEqualTo(1);

        assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current()).isEqualTo(2);
        assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).rejections())
                .isZero();
    }

    @Test
    void thePerConnectionBytesAreEnforcedAndTheCountReservationTakenFirstIsReturned() throws Exception {
        final AppFixture fixture = track(new AppFixture.Spec().bodyBytes(10).plain());
        final NioStrandServer server = acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = listen(server);
        final NioStrandClient client = fixture.clientBuilder().build();
        final NioStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final RequestResult rejected = fixture.result(
                connection.request(Request.of(TYPE, new byte[11])).result());

        assertThat(rejected.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
        assertThat(rejected.resource()).hasValue(Resource.OUTGOING_BYTES);
        assertThat(connection.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                .isZero();
        assertThat(connection.resourceUsage(Resource.OUTGOING_BYTES).current()).isZero();
        assertThat(connection.resourceUsage(Resource.OUTGOING_BYTES).rejections())
                .isEqualTo(1);
        assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current()).isZero();
    }

    @Test
    void anOwnerLimitTighterThanTheConnectionLimitRefusesAndTheConnectionShareTakenFirstIsReturned() throws Exception {
        final AppFixture.Spec spec = new AppFixture.Spec().connections(2).perConnection(4);
        spec.owner = 1;
        final AppFixture fixture = track(spec.plain());
        final NioStrandServer server = acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = listen(server);
        final NioStrandClient client = fixture.clientBuilder().build();
        final NioStrandConnection first = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        final NioStrandConnection second = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        first.request(Request.of(TYPE, bytes("a")));
        second.request(Request.of(TYPE, bytes("b")));
        final RequestResult refused =
                fixture.result(first.request(Request.of(TYPE, bytes("c"))).result());

        assertThat(refused.resource()).hasValue(Resource.OUTGOING_REQUESTS);
        assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).limit()).isEqualTo(2);
        assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current()).isEqualTo(2);
        assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).rejections())
                .isEqualTo(1);

        assertThat(first.resourceUsage(Resource.OUTGOING_REQUESTS).current()).isEqualTo(1);
    }

    @Test
    void aPerConnectionHandlerSlotShortageRefusesTheRequestAndReturnsTheCountAndBytesTakenFirst() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().connectionHandlerTasks(1).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final CompletableFuture<NioStrandConnection> serverSide = new CompletableFuture<>();
        final NioStrandServer app = acceptingServer(server)
                .handler(request -> {
                    serverSide.complete(request.connection());
                    hold.await();
                })
                .build();
        final Listener listener = listen(app);
        final NioStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        connection.request(Request.of(TYPE, bytes("first")));
        final NioStrandConnection accepted = serverSide.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        final RequestResult refused = clientFixture.result(
                connection.request(Request.of(TYPE, bytes("second"))).result());
        hold.countDown();

        assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        assertThat(accepted.resourceUsage(Resource.HANDLER_TASKS).rejections()).isEqualTo(1);
        assertThat(accepted.resourceUsage(Resource.HANDLER_TASKS).highWater()).isEqualTo(1);
        assertThat(app.resourceUsage(Resource.HANDLER_TASKS).rejections()).isZero();

        assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).current()).isEqualTo(1);
        assertThat(app.resourceUsage(Resource.INCOMING_BYTES).current()).isEqualTo(bytes("first").length);
    }

    @Test
    void refusingManyRequestsForSelfSaturationNeverEndsTheConnectionAndLaterRequestsStillWork() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().ownerIncoming(1, 1 << 20).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final BlockingQueue<IncomingRequest> seen = new LinkedBlockingQueue<>();
        final NioStrandServer app = acceptingServer(server)
                .handler(request -> {
                    seen.add(request);
                    if (request.payload()[0] == 'x') {
                        hold.await();
                    } else {
                        request.respond(Status.OK, bytes("ok"));
                    }
                })
                .build();
        final Listener listener = listen(app);
        final NioStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle occupying = connection.request(Request.of(TYPE, bytes("x")));
        assertThat(seen.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isNotNull();

        for (int i = 0; i < 5; i++) {
            final RequestResult refused = clientFixture.result(
                    connection.request(Request.of(TYPE, bytes("y"))).result());
            assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
            assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        }
        assertThat(connection.closed().isDone()).isFalse();
        hold.countDown();

        final IncomingRequest held = seen.poll(1, TimeUnit.SECONDS);
        assertThat(held).isNull();
        occupying.cancel();
        awaitTrue(() -> app.resourceUsage(Resource.INCOMING_REQUESTS).current() == 0);
        final RequestResult ok = clientFixture.result(
                connection.request(Request.of(TYPE, bytes("z"))).result());

        assertThat(ok.status()).isEqualTo(Status.OK);
        assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).rejections()).isEqualTo(5);
        assertThat(connection.closed().isDone()).isFalse();
    }

    @Test
    void aRetryAfterAResourceShortageIsJudgedAsEndedBeforeAnyShortage() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().ownerResponseBytes(4).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NioStrandServer app =
                acceptingServer(server).handler(seen::complete).build();
        final Listener listener = listen(app);
        final NioStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("q")));
        final IncomingRequest request = seen.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        final ResponseAcceptance shortage = server.result(request.respond(Status.OK, bytes("12345")));
        handle.cancel();
        awaitTrue(() -> request.ended().isDone());
        final ResponseAcceptance retried = server.result(request.respond(Status.OK, bytes("12345")));

        assertThat(shortage.kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
        assertThat(shortage.resource()).hasValue(Resource.RESPONSE_BYTES);

        assertThat(retried.kind()).isEqualTo(AcceptanceKind.REQUEST_ENDED);
        assertThat(app.resourceUsage(Resource.RESPONSE_BYTES).current()).isZero();
        assertThat(app.resourceUsage(Resource.RESPONSE_BYTES).rejections()).isEqualTo(1);
    }

    @Test
    void onlyOneResponseCommandWaitsPerRequestEvenWhenTheBodyIsEmptyAndReservesNothing() throws Exception {
        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        final EngineRig rig = EngineRig.server(received::add);
        try {
            rig.peer.request(EngineRig.TYPE, new byte[] {1});
            rig.settle();
            final IncomingRequest request = received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
            assertThat(request).isNotNull();
            rig.gate.closeGate();

            final Result<ResponseAcceptance> first = request.respond(Status.OK, new byte[0]);
            final Result<ResponseAcceptance> second = request.respond(Status.OK, new byte[0]);

            assertThat(first.isDone()).isFalse();
            assertThat(second.isDone()).isTrue();
            assertThat(second.resultNow().kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
            assertThat(second.resultNow().resource()).hasValue(Resource.RESPONSE_BYTES);
            rig.gate.openGate();
            awaitTrue(first::isDone);
            assertThat(first.resultNow().kind()).isEqualTo(AcceptanceKind.ACCEPTED);
            assertThat(request.respond(Status.OK, new byte[0]).resultNow().kind())
                    .isEqualTo(AcceptanceKind.ALREADY_RESPONDED);
        } finally {
            rig.close();
        }
    }

    private static final class CapturingHandler extends Handler {
        final List<LogRecord> records = new CopyOnWriteArrayList<>();

        @Override
        public void publish(final LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    }

    @Test
    void aSaturatedCallerRunsExecutorDoesNotRunTheHandlerOnTheTransportThread() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final AtomicInteger handled = new AtomicInteger();
        final NioStrandServer app = acceptingServer(server)
                .handler(request -> {
                    handled.incrementAndGet();
                    request.respond(Status.OK, bytes("ok"));
                })
                .build();
        final Listener listener = listen(app);
        final NioStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        server.executor.callerRuns = true;

        final RequestResult result = clientFixture.result(
                connection.request(Request.of(TYPE, bytes("x"))).result());

        assertThat(handled).hasValue(0);
        assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        assertThat(connection.closed().isDone()).isFalse();
        assertThat(connection.resourceUsage(Resource.HANDLER_TASKS).current()).isZero();
    }

    @Test
    void aHandlerExceptionAnswersWithAnEmptyInternalResponseKeepsTheConnectionAndIsOnlyLoggedLocally()
            throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NioStrandServer app = acceptingServer(server)
                .handler(request -> {
                    if (request.payload()[0] == 'b') {
                        request.respond(Status.OK, bytes("answered"));
                    }
                    if (request.payload()[0] != 'g') {
                        throw new IllegalStateException("secret-detail");
                    }
                    request.respond(Status.OK, bytes("fine"));
                })
                .build();
        final Listener listener = listen(app);
        final NioStrandConnection connection =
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

            assertThat(failed.status()).isEqualTo(Status.INTERNAL);
            assertThat(failed.certainty()).isEqualTo(Certainty.RESPONSE);
            assertThat(failed.payload()).isEmpty();

            assertThat(alreadyAnswered.status()).isEqualTo(Status.OK);
            assertThat(alreadyAnswered.payload()).isEqualTo(bytes("answered"));
            assertThat(fine.status()).isEqualTo(Status.OK);
            assertThat(connection.closed().isDone()).isFalse();
            awaitTrue(() -> capture.records.size() >= 2);
            assertThat(capture.records).allSatisfy(record -> {
                assertThat(record.getLevel()).isEqualTo(Level.WARNING);
                assertThat(record.getThrown()).hasMessage(IllegalStateException.class.getName());
                assertThat(record.getThrown()).hasStackTraceContaining("NioSaturationTest");
                assertThat(record.getMessage()).doesNotContain("secret-detail");
                assertThat(record.getThrown().toString()).doesNotContain("secret-detail");
            });
            awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        } finally {
            LOGGER.removeHandler(capture);
        }
    }

    @Test
    void cancelAndCloseProgressWhileRequestCountAndObservationLimitsAreFullAndTheDefaultCloseNoticeStillFits()
            throws Exception {
        final AppFixture fixture =
                track(new AppFixture.Spec().perConnection(2).observations(1, 64).plain());
        final NioStrandServer server = acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = listen(server);
        final NioStrandClient client = fixture.clientBuilder().build();
        final NioStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        final RequestHandle first = connection.request(Request.of(TYPE, bytes("a")));
        final RequestHandle second = connection.request(Request.of(TYPE, bytes("b")));
        final CountDownLatch release = new CountDownLatch(1);
        final Observation occupying = first.result().observe(fixture.pool, result -> await(release));

        final RequestResult countFull =
                connection.request(Request.of(TYPE, bytes("c"))).result().resultNow();
        final Observation general = second.result().observe(result -> {});
        final CompletableFuture<CloseNotice> notice = new CompletableFuture<>();
        final Observation closeNotice = connection.closed().observe(notice::complete);
        final Observation secondCloseObserver = connection.closed().observe(n -> {});

        assertThat(countFull.resource()).hasValue(Resource.OUTGOING_REQUESTS);
        assertThat(general.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);

        assertThat(closeNotice.isDone()).isFalse();
        assertThat(secondCloseObserver.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
        assertThat(connection.resourceUsage(Resource.OBSERVATIONS).current()).isEqualTo(1);

        first.cancel();
        second.cancel();
        awaitTrue(() -> first.result().isDone() && second.result().isDone());
        connection.close();
        final CloseNotice closed = notice.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(first.result().resultNow().status()).isEqualTo(Status.CANCELLED);
        assertThat(second.result().resultNow().status()).isEqualTo(Status.CANCELLED);
        assertThat(closed.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(connection.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                .isZero();
        assertThat(connection.resourceUsage(Resource.OUTGOING_REQUESTS).rejections())
                .isEqualTo(1);
        assertThat(occupying.isDone()).isFalse();
        release.countDown();
        awaitTrue(occupying::isDone);
        awaitTrue(() -> connection.resourceUsage(Resource.OBSERVATIONS).current() == 0);
    }

    @Test
    void abortProgressesWhileTheHandlerSlotsAreHeldByHandlersThatNeverReturn() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().connectionHandlerTasks(1).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final CountDownLatch started = new CountDownLatch(1);
        final NioStrandServer app = acceptingServer(server)
                .handler(request -> {
                    started.countDown();
                    await(hold);
                })
                .build();
        final Listener listener = listen(app);
        final NioStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle pending = connection.request(Request.of(TYPE, bytes("first")));
        assertThat(started.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        connection.abort();
        final Object notice = clientFixture.result(connection.closed());

        assertThat(notice).isNotNull();
        assertThat(pending.result().isDone()).isTrue();
        assertThat(app.resourceUsage(Resource.HANDLER_TASKS).current()).isEqualTo(1);
        hold.countDown();
        awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        awaitTrue(() -> app.resourceUsage(Resource.INCOMING_BYTES).current() == 0);
    }

    private static final class HeldExecutor implements Executor {
        private final Queue<Runnable> held = new ArrayDeque<>();

        @Override
        public synchronized void execute(final Runnable task) {
            held.add(task);
        }

        synchronized void runAll() {
            Runnable task;
            while ((task = held.poll()) != null) {
                task.run();
            }
        }
    }

    @Test
    void anObservationSlotIsKeptUntilAnExecutorThatDoesNotRunItsTasksFinallyRunsThemAndTheResultStaysReadable()
            throws Exception {
        final AppFixture fixture =
                track(new AppFixture.Spec().observations(1, 64).plain());
        final NioStrandServer server = acceptingServer(fixture)
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = listen(server);
        final NioStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("q")));
        awaitTrue(() -> handle.result().isDone());
        final HeldExecutor held = new HeldExecutor();

        final Observation observation = handle.result().observe(held, result -> {});
        final Observation rejected = handle.result().observe(result -> {});

        assertThat(observation.isDone()).isFalse();
        assertThat(connection.resourceUsage(Resource.OBSERVATIONS).current()).isEqualTo(1);
        assertThat(rejected.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
        assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
        held.runAll();
        assertThat(observation.isDone()).isTrue();
        awaitTrue(() -> connection.resourceUsage(Resource.OBSERVATIONS).current() == 0);
        assertThat(connection.resourceUsage(Resource.OBSERVATIONS).highWater()).isEqualTo(1);
        assertThat(connection.resourceUsage(Resource.OBSERVATIONS).rejections()).isEqualTo(1);
    }
}
