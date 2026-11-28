package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import io.netty.util.concurrent.Future;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyResultsTest {
    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (final AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private AppFixture track(final AppFixture fixture) {
        closeables.add(fixture);
        return fixture;
    }

    private NettyStrandConnection connect(final AppFixture fixture, final RequestHandler handler) throws Exception {
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(handler)
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.add(listener::close);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        closeables.add(connection::abort);
        return connection;
    }

    private static void awaitTrue(final BooleanSupplier condition) throws Exception {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("조건이 충족되지 않았다");
            }
            Thread.sleep(5);
        }
    }

    @Test
    void aResponseIsTheFutureSuccessValueOnTheConnectionEventLoop() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandConnection connection = connect(
                fixture,
                request -> request.respond(
                        Status.OK, bytes("echo:" + new String(request.payload(), StandardCharsets.UTF_8))));

        final Future<RequestResult> future = NettyResults.toFuture(
                connection.request(Request.of(TYPE, bytes("hi"))).result());
        final CompletableFuture<String> listenerThread = new CompletableFuture<>();
        future.addListener(
                done -> listenerThread.complete(Thread.currentThread().getName()));

        final RequestResult result = AppFixture.get(AppFixture.cf(future));
        assertThat(result.status()).isEqualTo(Status.OK);
        assertThat(result.certainty()).isEqualTo(Certainty.RESPONSE);
        assertThat(new String(result.payload(), StandardCharsets.UTF_8)).isEqualTo("echo:hi");
        assertThat(listenerThread.get(15, TimeUnit.SECONDS)).startsWith("nioEventLoopGroup");
    }

    @Test
    void errorResponseCancelAndDisconnectAreSuccessValuesNotFutureFailures() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandConnection connection = connect(fixture, request -> {
            if (new String(request.payload(), StandardCharsets.UTF_8).equals("err")) {
                request.respond(Status.INTERNAL, bytes("bad"));
            }
        });

        final Future<RequestResult> error = NettyResults.toFuture(
                connection.request(Request.of(TYPE, bytes("err"))).result());
        final RequestHandle slow = connection.request(Request.of(TYPE, bytes("slow")));
        final Future<RequestResult> cancelled = NettyResults.toFuture(slow.result());
        slow.cancel();
        assertThat(AppFixture.get(AppFixture.cf(error)).status()).isEqualTo(Status.INTERNAL);
        assertThat(AppFixture.get(AppFixture.cf(cancelled)).status()).isEqualTo(Status.CANCELLED);
        final RequestHandle pending = connection.request(Request.of(TYPE, bytes("pending")));
        final Future<RequestResult> disconnected = NettyResults.toFuture(pending.result());
        connection.abort();

        final RequestResult end = AppFixture.get(AppFixture.cf(disconnected));
        assertThat(disconnected.isSuccess()).isTrue();
        assertThat(end.certainty()).isNotNull();
        final Future<RequestResult> rejected = NettyResults.toFuture(
                connection.request(Request.of(TYPE, bytes("late"))).result());
        assertThat(AppFixture.get(AppFixture.cf(rejected)).status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(rejected.isSuccess()).isTrue();
    }

    @Test
    void completionDoesNotWaitForAppExecutorOrAppObservers() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandConnection connection = connect(fixture, seen::complete);
        final CountDownLatch release = new CountDownLatch(1);
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        handle.result().observe(result -> await(release));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);
        final Future<RequestResult> future = NettyResults.toFuture(handle.result());
        fixture.executor.rejecting = true;

        request.respond(Status.OK, bytes("ok"));

        awaitTrue(future::isDone);
        assertThat(future.isSuccess()).isTrue();
        assertThat(future.getNow().status()).isEqualTo(Status.OK);
        release.countDown();
    }

    @Test
    void conversionsAreIndependentAndCancellingOneAffectsNeitherTheOthersNorTheRequest() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final CountDownLatch answer = new CountDownLatch(1);
        final List<IncomingRequest> seen = new CopyOnWriteArrayList<>();
        final NettyStrandConnection connection = connect(fixture, request -> {
            seen.add(request);
            answer.countDown();
        });
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        final Future<RequestResult> a = NettyResults.toFuture(handle.result());
        final Future<RequestResult> b = NettyResults.toFuture(handle.result());
        final Future<RequestResult> c = NettyResults.toFuture(handle.result());

        assertThat(a).isNotSameAs(b);
        assertThat(b.cancel(false)).isTrue();
        assertThat(b.isCancelled()).isTrue();
        assertThat(answer.await(15, TimeUnit.SECONDS)).isTrue();
        assertThat(handle.result().isDone()).isFalse();
        assertThat(seen.get(0).ended().isDone()).isFalse();
        seen.get(0).respond(Status.OK, bytes("late"));

        final RequestResult first = AppFixture.get(AppFixture.cf(a));
        final RequestResult third = AppFixture.get(AppFixture.cf(c));
        assertThat(first.status()).isEqualTo(Status.OK);
        assertThat(third.payload()).isEqualTo(first.payload());
        assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
        assertThat(b.isCancelled()).isTrue();
        assertThat(NettyResults.toFuture(handle.result()).isSuccess()).isTrue();
    }

    @Test
    void cancellingACompletedFutureDoesNothingAndKeepsItsValue() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandConnection connection = connect(fixture, request -> request.respond(Status.OK, bytes("ok")));
        final Future<RequestResult> future = NettyResults.toFuture(
                connection.request(Request.of(TYPE, bytes("x"))).result());
        AppFixture.get(AppFixture.cf(future));

        assertThat(future.cancel(false)).isFalse();
        assertThat(future.isSuccess()).isTrue();
        assertThat(future.getNow().status()).isEqualTo(Status.OK);
    }

    @Test
    void realCancellationIsDoneByTheHandleAndFuturesStillReceiveTheCancelledResult() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandConnection connection = connect(fixture, request -> {});
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        final Future<RequestResult> future = NettyResults.toFuture(handle.result());

        handle.cancel();

        assertThat(AppFixture.get(AppFixture.cf(future)).status()).isEqualTo(Status.CANCELLED);
        assertThat(future.isCancelled()).isFalse();
    }

    @Test
    void saturationFailsTheFutureKeepsTheResultAndCancellingReleasesTheReservation() throws Exception {
        final AppFixture fixture =
                track(new AppFixture.Spec().observations(1, 64).plain());
        final NettyStrandConnection connection = connect(fixture, request -> {});
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("slow")));
        final Future<RequestResult> first = NettyResults.toFuture(handle.result());

        final Future<RequestResult> saturated = NettyResults.toFuture(handle.result());

        assertThat(saturated.isDone()).isTrue();
        assertThat(saturated.isSuccess()).isFalse();
        assertThat(saturated.isCancelled()).isFalse();
        assertThat(saturated.cause()).isInstanceOf(ResourceExhaustedException.class);
        assertThat(handle.result().isDone()).isFalse();
        assertThat(first.cancel(false)).isTrue();
        final Future<RequestResult> again = NettyResults.toFuture(handle.result());
        assertThat(again.isDone()).isFalse();
        handle.cancel();
        assertThat(AppFixture.get(AppFixture.cf(again)).status()).isEqualTo(Status.CANCELLED);
        assertThat(handle.result().resultNow().status()).isEqualTo(Status.CANCELLED);
    }

    @Test
    void listenerFailureIsNotRunElsewhereAndDoesNotChangeTheResultOrOtherListeners() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandConnection connection = connect(fixture, request -> request.respond(Status.OK, bytes("ok")));
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        final Future<RequestResult> future = NettyResults.toFuture(handle.result());
        final List<String> threads = new CopyOnWriteArrayList<>();
        final CompletableFuture<String> after = new CompletableFuture<>();
        future.addListener(done -> {
            threads.add(Thread.currentThread().getName());
            throw new IllegalStateException("listener boom");
        });
        future.addListener(done -> after.complete(Thread.currentThread().getName()));

        assertThat(after.get(15, TimeUnit.SECONDS)).startsWith("nioEventLoopGroup");
        assertThat(threads).hasSize(1).allMatch(name -> name.startsWith("nioEventLoopGroup"));
        assertThat(future.isSuccess()).isTrue();
        assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
    }

    @Test
    void completionAndLookupAreSeparateFromListenerExecutionWhenTheEventLoopRejects() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandConnection connection = connect(fixture, request -> request.respond(Status.OK, bytes("ok")));
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        awaitTrue(() -> handle.result().isDone());
        final Future<RequestResult> future = NettyResults.toFuture(handle.result());
        assertThat(future.isDone()).isTrue();
        fixture.group.shutdownGracefully(0, 0, TimeUnit.SECONDS).awaitUninterruptibly(15, TimeUnit.SECONDS);
        awaitTrue(() -> fixture.group.isTerminated());
        final AtomicInteger ran = new AtomicInteger();
        final String caller = Thread.currentThread().getName();
        future.addListener(done -> {
            ran.incrementAndGet();
            assertThat(Thread.currentThread().getName()).isNotEqualTo(caller);
        });
        Thread.sleep(200);

        assertThat(ran.get()).isZero();
        assertThat(future.isSuccess()).isTrue();
        assertThat(future.getNow().status()).isEqualTo(Status.OK);
        assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
    }

    @Test
    void rejectsResultsThatAreNotFromThisTransport() {
        final ResultCompletion<RequestResult> foreign =
                new ResultCompletion<>(Runnable::run, new ObservationBudget(1), new ObservationBudget(1));
        final Result<RequestResult> result = foreign;
        assertThatThrownBy(() -> NettyResults.toFuture(result)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NettyResults.toFuture(null)).isInstanceOf(NullPointerException.class);
    }

    private static void await(final CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
