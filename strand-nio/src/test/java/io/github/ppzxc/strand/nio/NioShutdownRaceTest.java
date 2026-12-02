package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings({"PMD.UnnecessaryModifier"})
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NioShutdownRaceTest extends NioShutdownFixture {
    @Test
    void closedDoesNotWaitForAHandlerThatNeverReturns()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
                try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                    final CountDownLatch handling = new CountDownLatch(1);
                    final CompletableFuture<@Nullable Void> releaseHandler = new CompletableFuture<>();
                    final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
                    final NioStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                            .handlerFactory(connection -> {
                                accepted.complete(connection);
                                return PreparedHandler.of(request -> {
                                    handling.countDown();
                                    releaseHandler.get(60, TimeUnit.SECONDS);
                                });
                            })
                            .build();
                    final Listener listener = listen(server);
                    final NioStrandConnection clientSide =
                            connect(clientFixture.clientBuilder().build(), listener);
                    clientFixture.requestWhenServed(clientSide, Request.of(TYPE, bytes("hold")), true);
                    if (!handling.await(15, TimeUnit.SECONDS)) {
                        throw new AssertionError("handling did not reach its gate");
                    }
                    final NioStrandConnection serverSide = accepted.get(15, TimeUnit.SECONDS);

                    serverSide.abort();
                    final CloseNotice notice = serverFixture.result(serverSide.closed());

                    assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
                    assertThat(server.resourceUsage(Resource.HANDLER_TASKS).current())
                            .isEqualTo(1);
                    assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                            .isZero();
                    releaseHandler.complete(null);
                    awaitTrue(() -> server.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
                }
            }
        });
    }

    @Test
    void racingCloseAndAbortFromManyThreadsKeepOneRetainedClosedResultAndReleaseEverythingOnce()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
                try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                    final NioStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                            .handler(r -> r.respond(Status.OK, new byte[0]))
                            .build();
                    final Listener listener = listen(server);
                    final NioStrandClient client = clientFixture.clientBuilder().build();
                    final List<NioStrandConnection> connections = new ArrayList<>();
                    for (int i = 0; i < 3; i++) {
                        connections.add(connect(client, listener));
                    }
                    new CloseAbortRace().run(connections);

                    for (final NioStrandConnection connection : connections) {
                        final CloseNotice notice = clientFixture.result(connection.closed());
                        assertThat(clientFixture.result(connection.closed())).isSameAs(notice);
                    }
                    assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                            .isZero();
                    AppFixtureSupport.get(server.shutdown());
                    assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                            .isZero();
                    assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
                }
            }
        });
    }

    @Test
    void shutdownCountsFromTheFirstCallEvenWhenTheGraceIsZero()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
                try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                    final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
                    final NioStrandServer server = server(serverFixture, Duration.ZERO, Duration.ofSeconds(5))
                            .handlerFactory(connection -> {
                                accepted.complete(connection);
                                return PreparedHandler.of(r -> {});
                            })
                            .build();
                    final Listener listener = listen(server);
                    final NioStrandConnection clientSide =
                            connect(clientFixture.clientBuilder().build(), listener);
                    final NioStrandConnection serverSide = accepted.get(15, TimeUnit.SECONDS);
                    clientSide.request(Request.of(TYPE, bytes("unanswered")));

                    AppFixtureSupport.get(server.shutdown());

                    assertThat(serverSide.closed().isDone()).isTrue();
                    assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
                    assertThat(((InetSocketAddress) listener.localAddress()).getPort())
                            .isPositive();
                }
            }
        });
    }
}
