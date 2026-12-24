package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class NettyStrandUsageMoreTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @ParameterizedTest
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void userCodeNeverRunsOnTheTransportThreadAndRunsOneAtATimePerConnection(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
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
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, fixture.clientBuilder().build(), listener);

        AppFixtureResults.requestWhenServed(fixture, connection, Request.of(TYPE, new byte[0]));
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
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void closeThenAbortAndTheRetainedClosedResultReleaseEverythingTheConnectionOwned(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(NettyStrandUsageSupport.acceptAll("p"))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, new byte[0]));
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppSupport.connect(closeables, client, listener);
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
        softly.assertThat(fixture.loops().poolIsShutdown()).isFalse();
        softly.assertThat(fixture.result(connection.closed())).isSameAs(notice);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void abortEndsTheConnectionImmediatelyAndThePeerSeesADisconnect(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(NettyStrandUsageSupport.acceptAll("p"))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> {});
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, fixture.clientBuilder().build(), listener);
        final NettyStrandConnection peer = accepted.get(15, TimeUnit.SECONDS);
        final RequestHandle pendingRequest = connection.request(Request.of(TYPE, AppSupport.bytes("never answered")));

        connection.abort();

        final CloseNotice notice = fixture.result(connection.closed());
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(fixture.result(peer.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        final RequestResult result = fixture.result(pendingRequest.result());
        softly.assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(result.certainty()).isIn(Certainty.UNKNOWN, Certainty.NOT_PROCESSED);
        final RequestResult afterEnd = fixture.result(
                connection.request(Request.of(TYPE, AppSupport.bytes("late"))).result());
        softly.assertThat(afterEnd.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(afterEnd.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void requestDeadlineStartsAtTheCallAndZeroExpiresImmediately(final String transport)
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

        final RequestResult immediate = fixture.result(connection
                .request(Request.of(TYPE, AppSupport.bytes("x")), RequestOptions.deadlineAfter(Duration.ZERO))
                .result());
        final RequestResult timedOut = fixture.result(connection
                .request(Request.of(TYPE, AppSupport.bytes("y")), RequestOptions.deadlineAfter(Duration.ofMillis(150)))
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
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture("tcp"));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(NettyStrandUsageSupport.acceptAll("p"))
                .handler(request -> request.respond(Status.OK, AppSupport.bytes("ok")))
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, fixture.clientBuilder().build(), listener);

        final RequestResult seconds = fixture.result(connection
                .request(
                        Request.of(TYPE, AppSupport.bytes("a")),
                        RequestOptions.deadlineAfter(Duration.ofSeconds(Long.MAX_VALUE)))
                .result());
        final RequestResult nanos = fixture.result(connection
                .request(
                        Request.of(TYPE, AppSupport.bytes("b")),
                        RequestOptions.deadlineAfter(Duration.ofNanos(Long.MAX_VALUE)))
                .result());

        assertThat(new int[] {seconds.status(), nanos.status()}).containsOnly(Status.OK);
    }

    @ParameterizedTest
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void outgoingRequestLimitRejectsLocallyAndReturnsTheReservations(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(NettyStrandUsageSupport.acceptAll("p"))
                .handler(request -> {})
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppSupport.connect(closeables, client, listener);
        final RequestHandle[] handles = new RequestHandle[8];
        for (int i = 0; i < handles.length; i++) {
            handles[i] = connection.request(Request.of(TYPE, AppSupport.bytes("held")));
        }

        final RequestResult rejected = fixture.result(connection
                .request(Request.of(TYPE, AppSupport.bytes("one too many")))
                .result());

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
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void clientWithoutAHandlerAnswersUnimplemented(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(NettyStrandUsageSupport.acceptAll("p"))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> {});
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        AppSupport.connect(closeables, fixture.clientBuilder().build(), listener);

        final RequestResult result = fixture.result(accepted.get(15, TimeUnit.SECONDS)
                .request(Request.of(TYPE, AppSupport.bytes("x")))
                .result());

        assertThat(result.status()).isEqualTo(Status.UNIMPLEMENTED);
    }
}
