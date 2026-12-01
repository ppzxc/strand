package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.Assertions;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings({"PMD.UnnecessaryModifier"})
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NioStrandConnectionLimitsTest extends NioTestFixture {
    @Test
    void theClientRefusesToStartAnAttemptWhenItsOwnConnectionSlotsAreUsed()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = new AppFixture.Builder()
                .owner(settings -> settings.connectionCount(1))
                .plain()) {
            final NioStrandServer server =
                    acceptingServer(fixture).handler(request -> {}).build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder().build();
            final NioStrandConnection first =
                    AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));

            final CompletableFuture<NioStrandConnection> second =
                    client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture();

            Assertions.assertThatThrownBy(() -> second.get(15, TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(ResourceExhaustedException.class);
            first.abort();
        }
    }

    @Test
    void aHugeRequestDeadlineBehavesLikeNoDeadlineWithoutOverflow()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final NioStrandServer server = acceptingServer(fixture)
                    .handler(request -> request.respond(Status.OK, bytes("ok")))
                    .build();
            final Listener listener = listen(server);
            final NioStrandConnection connection = AppFixtureSupport.get(
                    fixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));

            final RequestResult seconds = fixture.result(connection
                    .request(
                            Request.of(TYPE, bytes("a")),
                            RequestOptions.deadlineAfter(Duration.ofSeconds(Long.MAX_VALUE)))
                    .result());
            final RequestResult nanos = fixture.result(connection
                    .request(
                            Request.of(TYPE, bytes("b")),
                            RequestOptions.deadlineAfter(Duration.ofNanos(Long.MAX_VALUE)))
                    .result());

            softly.assertThat(seconds.status()).isEqualTo(Status.OK);
            softly.assertThat(nanos.status()).isEqualTo(Status.OK);
        }
        softly.assertAll();
    }

    @Test
    void anUnresolvedLoopbackNameIsResolvedInsideTheResolveSlot()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final NioStrandServer server =
                    acceptingServer(fixture).handler(request -> {}).build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder().build();

            final NioStrandConnection connection =
                    AppFixtureSupport.get(client.connect(InetSocketAddress.createUnresolved(
                            "localhost", ((InetSocketAddress) listener.localAddress()).getPort())));

            softly.assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).highWater())
                    .isEqualTo(1);
            softly.assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current())
                    .isZero();
            connection.abort();
        }
        softly.assertAll();
    }

    @Test
    void anAcceptedSocketThatRacesTheListenerCloseIsClosedNotRegistered()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final NioStrandServer server =
                    acceptingServer(fixture).handler(request -> {}).build();
            final Listener listener = listen(server);
            try (final ServerSocketChannel helper = ServerSocketChannel.open()) {
                helper.bind(AppFixtureSupport.anyLoopback());
                try (final SocketChannel client = SocketChannel.open(helper.getLocalAddress())) {
                    softly.assertThat(client.isConnected()).isTrue();
                    try (final SocketChannel accepted = helper.accept()) {
                        final AtomicInteger registered = new AtomicInteger();
                        listener.close();

                        listener.handleAccepted(accepted, channel -> registered.incrementAndGet());

                        softly.assertThat(registered.get()).isZero();
                        softly.assertThat(accepted.isOpen()).isFalse();
                    }
                }
            }
        }
        softly.assertAll();
    }

    @Test
    void requestsQueuedBehindASlowHandlerAreNotStartedOnceTheConnectionHasEnded()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CountDownLatch firstEntered = new CountDownLatch(1);
                final CountDownLatch release = new CountDownLatch(1);
                final AtomicInteger started = new AtomicInteger();
                final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
                final NioStrandServer app = acceptingServer(server)
                        .handlerFactory(connection -> {
                            accepted.complete(connection);
                            return PreparedHandler.of(request -> {
                                started.incrementAndGet();
                                firstEntered.countDown();
                                release.await();
                            });
                        })
                        .build();
                final Listener listener = listen(app);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                clientFixture.requestWhenServed(connection, Request.of(TYPE, bytes("probe")), true);
                connection.request(Request.of(TYPE, bytes("b")));
                connection.request(Request.of(TYPE, bytes("c")));
                awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 3);

                connection.abort();
                server.result(accepted.get(15, TimeUnit.SECONDS).closed());
                release.countDown();

                awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
                assertThat(started.get()).isEqualTo(1);
            }
        }
    }
}
