package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyStrandPreparationFailureMoreTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void aPlaintextClientNeverTalksToATlsServerAndFailsWithoutFallingBackToPlaintext()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture tlsFixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(true));
        final AppFixture plainFixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(false));
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NettyStrandServer server = tlsFixture
                .serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = AppSupport.listen(closeables, server);

        final PreparationFailure clientFailure = NettyStrandPreparationFailureSupport.failureOf(
                AppSupport.completionOf(plainFixture.clientBuilder().build().connect(AppSupport.loopback(listener))));
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        softly.assertThat(clientFailure.stage()).isIn(PreparationStage.HELLO, PreparationStage.AUTHENTICATION);
        softly.assertThat(serverFailure).isNotNull();
        softly.assertThat(serverFailure.stage()).isEqualTo(PreparationStage.SECURITY);
        softly.assertAll();
    }

    @Test
    void aTlsClientNeverFallsBackToPlaintextAgainstAPlaintextServer()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture tlsFixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(true));
        final AppFixture plainFixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(false));
        final NettyStrandServer server = plainFixture
                .serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = AppSupport.listen(closeables, server);

        final PreparationFailure clientFailure = NettyStrandPreparationFailureSupport.failureOf(
                AppSupport.completionOf(tlsFixture.clientBuilder().build().connect(AppSupport.loopback(listener))));

        assertThat(clientFailure.stage()).isEqualTo(PreparationStage.SECURITY);
    }

    @Test
    void theClientPreparationDeadlineCountsFromTheConnectCallAndEndsAStuckAuthentication()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(false));
        final CountDownLatch never = new CountDownLatch(1);
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> {
                    never.await();
                    return AuthenticationResult.accepted("late");
                })
                .handler(r -> {})
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = fixture.clientBuilder()
                .preparationDeadline(Duration.ofMillis(300))
                .build();

        final PreparationFailure clientFailure = NettyStrandPreparationFailureSupport.failureOf(
                AppSupport.completionOf(client.connect(AppSupport.loopback(listener))));

        assertThat(clientFailure.cause()).isInstanceOf(PreparationDeadlineExceededException.class);
        AppSupport.awaitTrue(
                () -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        never.countDown();
    }

    @Test
    void theServerPreparationDeadlineCountsFromTheTcpAcceptAndEndsAStuckAuthentication()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(false));
        final CountDownLatch never = new CountDownLatch(1);
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .preparationDeadline(Duration.ofMillis(300))
                .authenticate(credentials -> {
                    never.await();
                    return AuthenticationResult.accepted("late");
                })
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = fixture.clientBuilder().build();

        final CompletableFuture<NettyStrandConnection> attempt =
                AppSupport.completionOf(client.connect(AppSupport.loopback(listener)));
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        softly.assertThat(serverFailure).isNotNull();
        softly.assertThat(serverFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        softly.assertThat(serverFailure.cause()).isInstanceOf(PreparationDeadlineExceededException.class);
        AppSupport.awaitTrue(
                () -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        never.countDown();
        AppSupport.awaitTrue(
                () -> server.resourceUsage(Resource.AUTHENTICATION_TASKS).current() == 0);
        softly.assertThat(
                        NettyStrandPreparationFailureSupport.failureOf(attempt).cause())
                .isNotNull();
        softly.assertAll();
    }

    @Test
    void connectToAClosedPortFailsAtTheConnectionStageAndReturnsTheSlots()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(false));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final InetSocketAddress closedPort = AppSupport.loopback(listener);
        listener.close();
        AppFixture.get(listener.closed());
        final NettyStrandClient client = fixture.clientBuilder().build();

        final PreparationFailure failure =
                NettyStrandPreparationFailureSupport.failureOf(AppSupport.completionOf(client.connect(closedPort)));

        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isInstanceOf(ConnectException.class);
        AppSupport.awaitTrue(
                () -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        softly.assertThat(client.resourceUsage(Resource.PREPARING_CONNECTIONS).current())
                .isZero();
        softly.assertThat(client.resourceUsage(Resource.FRAME_ASSEMBLY_BYTES).current())
                .isZero();
        softly.assertAll();
    }

    @Test
    void anUnresolvableHostFailsAtTheConnectionStageAndReturnsTheResolveSlot()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(false));
        final NettyStrandClient client = fixture.clientBuilder().build();

        final PreparationFailure failure = NettyStrandPreparationFailureSupport.failureOf(
                AppSupport.completionOf(client.connect(InetSocketAddress.createUnresolved("no-such-host.invalid", 9))));

        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isInstanceOf(UnknownHostException.class);
        softly.assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current())
                .isZero();
        softly.assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).highWater())
                .isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void whenConnectionSlotsRunOutTheServerClosesTheSocketAtOnceAndReportsTheLimit()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixtureLimits.plain(8, 8, 1));
        final AppFixture clientFixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(false));
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NettyStrandServer server = serverFixture
                .serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(NettyStrandPreparationFailureSupport::request)
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppSupport.loopback(listener)));

        final PreparationFailure clientFailure = NettyStrandPreparationFailureSupport.failureOf(
                AppSupport.completionOf(client.connect(AppSupport.loopback(listener))));
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        softly.assertThat(clientFailure.stage()).isIn(PreparationStage.HELLO, PreparationStage.CONNECTION);
        softly.assertThat(serverFailure).isNotNull();
        softly.assertThat(serverFailure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(serverFailure.cause())
                .isInstanceOf(ResourceExhaustedException.class)
                .extracting(cause -> ((ResourceExhaustedException) cause).resource())
                .isIn(Resource.TOTAL_CONNECTIONS, Resource.PREPARING_CONNECTIONS);
        softly.assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).rejections()
                        + server.resourceUsage(Resource.PREPARING_CONNECTIONS).rejections())
                .isGreaterThanOrEqualTo(1);
        first.close();
        clientFixture.result(first.closed());
        AppSupport.awaitTrue(
                () -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        final NettyStrandConnection again = AppFixture.get(client.connect(AppSupport.loopback(listener)));
        again.abort();
        softly.assertAll();
    }

    @Test
    void cancellingTheReturnedStageDoesNotCancelTheConnectionAttempt()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(false));
        final CountDownLatch established = new CountDownLatch(1);
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> {
                    established.countDown();
                    return PreparedHandler.of(r -> {});
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = fixture.clientBuilder().build();

        final CompletableFuture<NettyStrandConnection> stage =
                AppSupport.completionOf(client.connect(AppSupport.loopback(listener)));
        stage.cancel(true);

        softly.assertThat(established.await(15, TimeUnit.SECONDS)).isTrue();
        AppSupport.awaitTrue(
                () -> client.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 0);
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void aServerThatCannotBeReachedReportsAnUnusedRequestResultOnlyThroughRetainedResults()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(false));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppSupport.loopback(listener)));
        connection.abort();
        fixture.result(connection.closed());

        final RequestResult rejected = fixture.result(
                connection.request(Request.of(TYPE, AppSupport.bytes("x"))).result());

        assertThat(rejected.status()).isEqualTo(Status.UNAVAILABLE);
    }

    @Test
    void aPreparationDeadlineThatHasAlreadyPassedFailsAtTheConnectionStage()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(false));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client =
                fixture.clientBuilder().preparationDeadline(Duration.ofNanos(1)).build();

        final PreparationFailure failure = NettyStrandPreparationFailureSupport.failureOf(
                AppSupport.completionOf(client.connect(AppSupport.loopback(listener))));

        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isInstanceOf(PreparationDeadlineExceededException.class);
        AppSupport.awaitTrue(
                () -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        softly.assertAll();
    }
}
