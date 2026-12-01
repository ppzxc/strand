package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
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
class NioConnectionFailureTest extends NioTestFixture {
    @Test
    void connectToAClosedPortFailsAtTheConnectionStageAndReturnsTheSlots()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .handler(r -> {})
                    .build();
            final Listener listener = listen(server);
            final InetSocketAddress closedPort = AppFixtureSupport.loopback(listener);
            listener.close();
            final NioStrandClient client = fixture.clientBuilder().build();

            final PreparationFailure failure =
                    failureOf(client.connect(closedPort).toCompletableFuture());

            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
            Assertions.assertAll(() -> {
                assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
                assertThat(failure.cause()).isInstanceOf(ConnectException.class);
                assertThat(client.resourceUsage(Resource.PREPARING_CONNECTIONS).current())
                        .isZero();
                assertThat(client.resourceUsage(Resource.FRAME_ASSEMBLY_BYTES).current())
                        .isZero();
            });
        }
    }

    @Test
    void anUnresolvableHostFailsAtTheConnectionStageAndReturnsTheResolveSlot()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
            final NioStrandClient client = fixture.clientBuilder().build();

            final PreparationFailure failure =
                    failureOf(client.connect(InetSocketAddress.createUnresolved("no-such-host.invalid", 9))
                            .toCompletableFuture());

            Assertions.assertAll(() -> {
                assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
                assertThat(failure.cause()).isInstanceOf(UnknownHostException.class);
                assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current())
                        .isZero();
                assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).highWater())
                        .isEqualTo(1);
            });
        }
    }

    @Test
    void whenConnectionSlotsRunOutTheServerClosesTheSocketAtOnceAndReportsTheLimit()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture serverFixture = AppFixtureFactory.plain(8, 8, 1)) {
            closeables.add(serverFixture::close);
            try (final AppFixture clientFixture = fixture(false)) {
                final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
                final NioStrandServer server = serverFixture
                        .serverBuilder()
                        .authenticate(c -> AuthenticationResult.accepted("p"))
                        .handler(NioTestFixture::request)
                        .onConnectionFailure(serverFailures::add)
                        .build();
                final Listener listener = listen(server);
                final NioStrandClient client = clientFixture.clientBuilder().build();
                final NioStrandConnection first =
                        AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));

                final PreparationFailure clientFailure = failureOf(
                        client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture());
                final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

                Assertions.assertAll(() -> {
                    assertThat(clientFailure.stage()).isIn(PreparationStage.HELLO, PreparationStage.CONNECTION);
                    assertThat(serverFailure).isNotNull();
                    assertThat(serverFailure.stage()).isEqualTo(PreparationStage.CONNECTION);
                    assertThat(serverFailure.cause())
                            .isInstanceOfSatisfying(
                                    ResourceExhaustedException.class,
                                    exhausted -> assertThat(exhausted.resource())
                                            .isIn(Resource.TOTAL_CONNECTIONS, Resource.PREPARING_CONNECTIONS));
                    assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).rejections()
                                    + server.resourceUsage(Resource.PREPARING_CONNECTIONS)
                                            .rejections())
                            .isGreaterThanOrEqualTo(1);
                });

                first.close();
                clientFixture.result(first.closed());
                awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
                final NioStrandConnection again =
                        AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));
                again.abort();
            }
        }
    }

    @Test
    void cancellingTheReturnedStageDoesNotCancelTheConnectionAttempt()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
            final CountDownLatch established = new CountDownLatch(1);
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .handlerFactory(connection -> {
                        established.countDown();
                        return PreparedHandler.of(r -> {});
                    })
                    .build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder().build();

            final CompletableFuture<NioStrandConnection> stage =
                    client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture();
            stage.cancel(true);

            if (!established.await(15, TimeUnit.SECONDS)) {
                throw new AssertionError("handler factory did not establish the connection");
            }
            awaitTrue(() -> client.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 0);
            assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                    .isEqualTo(1);
        }
    }

    @Test
    void anAddressThatIsNotTcpIsRejectedAtOnce()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
            final NioStrandClient client = fixture.clientBuilder().build();

            assertThatThrownBy(() -> client.connect(new UnsupportedAddress()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void aServerThatCannotBeReachedReportsAnUnusedRequestResultOnlyThroughRetainedResults()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .handler(r -> {})
                    .build();
            final Listener listener = listen(server);
            final NioStrandConnection connection = AppFixtureSupport.get(
                    fixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
            connection.abort();
            fixture.result(connection.closed());

            final RequestResult rejected = fixture.result(
                    connection.request(Request.of(TYPE, bytes("x"))).result());

            assertThat(rejected.status()).isEqualTo(Status.UNAVAILABLE);
        }
    }

    @Test
    void aFactoryThatReturnsNothingIsAFactoryStageFailure()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
            final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .handlerFactory(connection -> null)
                    .onConnectionFailure(serverFailures::add)
                    .build();
            final Listener listener = listen(server);

            AppFixtureSupport.get(fixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
            final PreparationFailure failure = serverFailures.poll(15, TimeUnit.SECONDS);

            Assertions.assertAll(() -> {
                assertThat(failure).isNotNull();
                assertThat(failure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
                assertThat(failure.cause()).isInstanceOf(IllegalStateException.class);
            });
        }
    }

    @Test
    void thePeerEndedDuringPreparationIsKeptAsTheCloseNotice()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(credentials -> AuthenticationResult.rejected())
                    .handler(r -> {})
                    .build();
            final Listener listener = listen(server);

            final PreparationFailure failure = failureOf(fixture.clientBuilder()
                    .build()
                    .connect(AppFixtureSupport.loopback(listener))
                    .toCompletableFuture());

            assertThat(failure.cause()).isInstanceOfSatisfying(ConnectionEndedException.class, ended -> {
                final CloseNotice notice = ended.notice();
                assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
                assertThat(notice.errorCode()).isEqualTo(7);
                assertThat(notice.sender()).hasValue(CloseNotice.Sender.PEER);
            });
        }
    }

    private static final class UnsupportedAddress extends SocketAddress {
        private static final long serialVersionUID = 1L;
    }
}
