package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import io.netty.util.concurrent.Future;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyResultsTest {
    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private NettyStrandConnection connect(final AppFixture fixture, final RequestHandler handler)
            throws InterruptedException, ExecutionException, TimeoutException {
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(handler)
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        closeables.track(connection::abort);
        return connection;
    }

    private static void awaitTrue(final BooleanSupplier condition)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("조건이 충족되지 않았다");
            }
            Thread.sleep(5);
        }
    }

    @Test
    void aResponseIsTheFutureSuccessValueOnTheConnectionEventLoop()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandConnection connection = connect(
                fixture,
                request -> request.respond(
                        Status.OK, bytes("echo:" + new String(request.payload(), StandardCharsets.UTF_8))));

        final Future<RequestResult> future = NettyResults.toFuture(
                connection.request(Request.of(TYPE, bytes("hi"))).result());
        final CompletableFuture<String> listenerThread = new CompletableFuture<>();
        future.addListener(
                done -> listenerThread.complete(Thread.currentThread().getName()));

        final RequestResult result = AppFixture.get(AppFixture.completionOf(future));
        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(new String(result.payload(), StandardCharsets.UTF_8)).isEqualTo("echo:hi");
        softly.assertThat(listenerThread.get(15, TimeUnit.SECONDS)).startsWith("nioEventLoopGroup");
        softly.assertAll();
    }

    @Test
    void errorResponseCancelAndDisconnectAreSuccessValuesNotFutureFailures()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandConnection connection = connect(fixture, request -> {
            if (Objects.equals(new String(request.payload(), StandardCharsets.UTF_8), "err")) {
                request.respond(Status.INTERNAL, bytes("bad"));
            }
        });

        final Future<RequestResult> error = NettyResults.toFuture(
                connection.request(Request.of(TYPE, bytes("err"))).result());
        final RequestHandle slow = connection.request(Request.of(TYPE, bytes("slow")));
        final Future<RequestResult> cancelled = NettyResults.toFuture(slow.result());
        slow.cancel();
        softly.assertThat(AppFixture.get(AppFixture.completionOf(error)).status())
                .isEqualTo(Status.INTERNAL);
        softly.assertThat(AppFixture.get(AppFixture.completionOf(cancelled)).status())
                .isEqualTo(Status.CANCELLED);
        final RequestHandle pending = connection.request(Request.of(TYPE, bytes("pending")));
        final Future<RequestResult> disconnected = NettyResults.toFuture(pending.result());
        connection.abort();

        final RequestResult end = AppFixture.get(AppFixture.completionOf(disconnected));
        softly.assertThat(disconnected.isSuccess()).isTrue();
        softly.assertThat(end.certainty()).isNotNull();
        final Future<RequestResult> rejected = NettyResults.toFuture(
                connection.request(Request.of(TYPE, bytes("late"))).result());
        softly.assertThat(AppFixture.get(AppFixture.completionOf(rejected)).status())
                .isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(rejected.isSuccess()).isTrue();
        softly.assertAll();
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "This test directly checks Netty Future.getNow after completion; that is the API under test.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void completionDoesNotWaitForAppExecutorOrAppObservers()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(AppFixture.plain());
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandConnection connection = connect(fixture, seen::complete);
        final CountDownLatch release = new CountDownLatch(1);
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        handle.result().observe(result -> await(release));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);
        final Future<RequestResult> future = NettyResults.toFuture(handle.result());
        fixture.rejectExecutorTasks();

        request.respond(Status.OK, bytes("ok"));

        awaitTrue(future::isDone);
        softly.assertThat(future.isSuccess()).isTrue();
        softly.assertThat(future.getNow().status()).isEqualTo(Status.OK);
        release.countDown();
        softly.assertAll();
    }

    @Test
    void conversionsAreIndependentAndCancellingOneAffectsNeitherTheOthersNorTheRequest()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(AppFixture.plain());
        final CountDownLatch answer = new CountDownLatch(1);
        final List<IncomingRequest> seen = new CopyOnWriteArrayList<>();
        final NettyStrandConnection connection = connect(fixture, request -> {
            seen.add(request);
            answer.countDown();
        });
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        final Future<RequestResult> firstFuture = NettyResults.toFuture(handle.result());
        final Future<RequestResult> cancelledFuture = NettyResults.toFuture(handle.result());
        final Future<RequestResult> thirdFuture = NettyResults.toFuture(handle.result());

        softly.assertThat(firstFuture).isNotSameAs(cancelledFuture);
        softly.assertThat(cancelledFuture.cancel(false)).isTrue();
        softly.assertThat(cancelledFuture.isCancelled()).isTrue();
        softly.assertThat(answer.await(15, TimeUnit.SECONDS)).isTrue();
        softly.assertThat(handle.result().isDone()).isFalse();
        softly.assertThat(seen.get(0).ended().isDone()).isFalse();
        seen.get(0).respond(Status.OK, bytes("late"));

        final RequestResult first = AppFixture.get(AppFixture.completionOf(firstFuture));
        final RequestResult third = AppFixture.get(AppFixture.completionOf(thirdFuture));
        softly.assertThat(first.status()).isEqualTo(Status.OK);
        softly.assertThat(third.payload()).isEqualTo(first.payload());
        softly.assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
        softly.assertThat(cancelledFuture.isCancelled()).isTrue();
        softly.assertThat(NettyResults.toFuture(handle.result()).isSuccess()).isTrue();
        softly.assertAll();
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "This test directly checks Netty Future.getNow after completion; that is the API under test.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void cancellingACompletedFutureDoesNothingAndKeepsItsValue()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandConnection connection = connect(fixture, request -> request.respond(Status.OK, bytes("ok")));
        final Future<RequestResult> future = NettyResults.toFuture(
                connection.request(Request.of(TYPE, bytes("x"))).result());
        AppFixture.get(AppFixture.completionOf(future));

        softly.assertThat(future.cancel(false)).isFalse();
        softly.assertThat(future.isSuccess()).isTrue();
        softly.assertThat(future.getNow().status()).isEqualTo(Status.OK);
        softly.assertAll();
    }

    @Test
    void realCancellationIsDoneByTheHandleAndFuturesStillReceiveTheCancelledResult()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandConnection connection = connect(fixture, request -> {});
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        final Future<RequestResult> future = NettyResults.toFuture(handle.result());

        handle.cancel();

        softly.assertThat(AppFixture.get(AppFixture.completionOf(future)).status())
                .isEqualTo(Status.CANCELLED);
        softly.assertThat(future.isCancelled()).isFalse();
        softly.assertAll();
    }

    @Test
    void saturationFailsTheFutureKeepsTheResultAndCancellingReleasesTheReservation()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture =
                closeables.track(new AppFixture.LimitSpec().observations(1, 64).plain());
        final NettyStrandConnection connection = connect(fixture, request -> {});
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("slow")));
        final Future<RequestResult> first = NettyResults.toFuture(handle.result());

        final Future<RequestResult> saturated = NettyResults.toFuture(handle.result());

        softly.assertThat(saturated.isDone()).isTrue();
        softly.assertThat(saturated.isSuccess()).isFalse();
        softly.assertThat(saturated.isCancelled()).isFalse();
        softly.assertThat(saturated.cause()).isInstanceOf(ResourceExhaustedException.class);
        softly.assertThat(handle.result().isDone()).isFalse();
        softly.assertThat(first.cancel(false)).isTrue();
        final Future<RequestResult> again = NettyResults.toFuture(handle.result());
        softly.assertThat(again.isDone()).isFalse();
        handle.cancel();
        softly.assertThat(AppFixture.get(AppFixture.completionOf(again)).status())
                .isEqualTo(Status.CANCELLED);
        softly.assertThat(handle.result().resultNow().status()).isEqualTo(Status.CANCELLED);
        softly.assertAll();
    }

    @Test
    void listenerFailureIsNotRunElsewhereAndDoesNotChangeTheResultOrOtherListeners()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(AppFixture.plain());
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

        softly.assertThat(after.get(15, TimeUnit.SECONDS)).startsWith("nioEventLoopGroup");
        softly.assertThat(threads).hasSize(1).allMatch(name -> name.startsWith("nioEventLoopGroup"));
        softly.assertThat(future.isSuccess()).isTrue();
        softly.assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
        softly.assertAll();
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "This test directly checks Netty Future.getNow after EventLoop shutdown; that is the API under test.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void completionAndLookupAreSeparateFromListenerExecutionWhenTheEventLoopRejects()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandConnection connection = connect(fixture, request -> request.respond(Status.OK, bytes("ok")));
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        awaitTrue(() -> handle.result().isDone());
        final Future<RequestResult> future = NettyResults.toFuture(handle.result());
        softly.assertThat(future.isDone()).isTrue();
        fixture.shutdownEventLoops();
        awaitTrue(fixture::eventLoopsTerminated);
        final AtomicReference<String> listenerThread = new AtomicReference<>();
        future.addListener(done -> listenerThread.set(Thread.currentThread().getName()));
        Thread.sleep(200);

        softly.assertThat(listenerThread.get()).isNull();
        softly.assertThat(future.isSuccess()).isTrue();
        softly.assertThat(future.getNow().status()).isEqualTo(Status.OK);
        softly.assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
        softly.assertAll();
    }

    @Test
    void rejectsResultsThatAreNotFromThisTransport() {
        final SoftAssertions softly = new SoftAssertions();

        final ResultCompletion<RequestResult> foreign =
                new ResultCompletion<>(Runnable::run, new ObservationBudget(1), new ObservationBudget(1));
        final Result<RequestResult> result = foreign;
        softly.assertThatThrownBy(() -> NettyResults.toFuture(result)).isInstanceOf(IllegalArgumentException.class);
        softly.assertThatThrownBy(() -> NettyResults.toFuture(null)).isInstanceOf(NullPointerException.class);
        softly.assertAll();
    }

    private static void await(final CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
