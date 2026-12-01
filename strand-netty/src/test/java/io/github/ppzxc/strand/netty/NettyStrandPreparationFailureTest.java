package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.CloseNotice.Kind;
import io.github.ppzxc.strand.api.CloseNotice.Sender;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import java.io.IOException;
import java.net.BindException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import javax.net.ssl.SSLException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyStrandPreparationFailureTest {

    private static final String SECRET = "TOP-SECRET-TOKEN";

    private final TrackedResources closeables = new TrackedResources();

    private static final class NonTcpSocketAddress extends SocketAddress {
        private static final long serialVersionUID = 1L;
    }

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    private static AppFixture fixture(final boolean tls) {
        return tls ? AppFixture.tls() : AppFixture.plain();
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private Listener listen(final NettyStrandServer server)
            throws InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        return listener;
    }

    private static PreparationFailure failureOf(final CompletableFuture<?> stage)
            throws InterruptedException, ExecutionException, TimeoutException {
        try {
            stage.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof CompletionException) {
                cause = cause.getCause();
            }
            assertThat(cause).isInstanceOf(PreparationFailedException.class);
            return Assertions.assertInstanceOf(PreparationFailedException.class, cause)
                    .failure();
        }
        throw new AssertionError("연결이 성공했다");
    }

    private static void awaitTrue(final BooleanSupplier condition)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            Thread.sleep(10);
        }
    }

    private static boolean containsSecret(final Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (String.valueOf(t.getMessage()).contains(SECRET) || t.toString().contains(SECRET)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void listenFailureIsAnAsynchronousFailureOfTheStage()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(fixture(false));
        final NettyStrandServer first = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = listen(first);
        final NettyStrandServer second = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();

        final CompletableFuture<Listener> stage = AppFixture.completionOf(second.listen(listener.localAddress()));

        assertThatThrownBy(() -> stage.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(BindException.class);
    }

    @Test
    void listenSucceedsAtBindingWithoutAnyConnectionAndReportsTheBoundAddress()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(fixture(false));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();

        final Listener listener = listen(server);

        assertThat(((InetSocketAddress) listener.localAddress()).getPort()).isPositive();
        listener.close();
        listener.close();
    }

    @Test
    void rejectedCredentialsFailBothSidesAtTheAuthenticationStageWithoutLeakingTheSecret()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(false));
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.rejected())
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder()
                .credentials(Credentials.of("BEARER", bytes(SECRET)))
                .build();

        final PreparationFailure clientFailure =
                failureOf(AppFixture.completionOf(client.connect(AppFixture.loopback(listener))));
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        softly.assertThat(clientFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        softly.assertThat(serverFailure).isNotNull();
        softly.assertThat(serverFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        softly.assertThat(serverFailure.cause()).isInstanceOf(AuthenticationRejectedException.class);
        softly.assertThat(serverFailure.remoteAddress()).isInstanceOf(InetSocketAddress.class);
        softly.assertThat(containsSecret(clientFailure.cause())).isFalse();
        softly.assertThat(containsSecret(serverFailure.cause())).isFalse();
        softly.assertThat(clientFailure.toString()).doesNotContain(SECRET);
        softly.assertThat(Credentials.of("BEARER", bytes(SECRET)).toString()).doesNotContain(SECRET);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        softly.assertThat(client.resourceUsage(Resource.PREPARING_CONNECTIONS).current())
                .isZero();
        softly.assertThat(server.resourceUsage(Resource.AUTHENTICATION_TASKS).current())
                .isZero();
        softly.assertAll();
    }

    @Test
    void aVerifierThatThrowsIsAPreparationFailureWithThatCause()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(false));
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final IllegalStateException boom = new IllegalStateException("인증 저장소 오류");
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> {
                    throw boom;
                })
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);

        final PreparationFailure clientFailure = failureOf(
                AppFixture.completionOf(fixture.clientBuilder().build().connect(AppFixture.loopback(listener))));
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        softly.assertThat(clientFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        softly.assertThat(serverFailure).isNotNull();
        softly.assertThat(serverFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        softly.assertThat(serverFailure.cause()).isSameAs(boom);
        softly.assertAll();
    }

    @Test
    void anUnavailableAuthenticationServiceFailsThePreparation()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(false));
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.unavailable())
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);

        final PreparationFailure clientFailure = failureOf(
                AppFixture.completionOf(fixture.clientBuilder().build().connect(AppFixture.loopback(listener))));

        softly.assertThat(clientFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        softly.assertThat(serverFailures.poll(15, TimeUnit.SECONDS)).isNotNull();
        softly.assertAll();
    }

    @Test
    void aFactoryFailureIsReportedAtTheFactoryStage()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(false));
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final IllegalStateException boom = new IllegalStateException("상태 생성 실패");
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> {
                    throw boom;
                })
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        softly.assertThat(serverFailure).isNotNull();
        softly.assertThat(serverFailure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
        softly.assertThat(serverFailure.cause()).isSameAs(boom);
        softly.assertThat(fixture.result(connection.closed()).kind()).isEqualTo(Kind.ERROR_CLOSE);
        awaitTrue(() -> server.resourceUsage(Resource.FACTORY_TASKS).current() == 0);
        softly.assertAll();
    }

    @Test
    void aFactoryResultThatCouldNotBeActivatedIsDisposedAndNeverHandlesRequests()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(false));
        final CountDownLatch factoryEntered = new CountDownLatch(1);
        final CountDownLatch releaseFactory = new CountDownLatch(1);
        final AtomicBoolean disposed = new AtomicBoolean();
        final AtomicBoolean handled = new AtomicBoolean();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> {
                    factoryEntered.countDown();
                    releaseFactory.await();
                    return PreparedHandler.of(request -> handled.set(true), () -> disposed.set(true));
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        softly.assertThat(factoryEntered.await(15, TimeUnit.SECONDS)).isTrue();

        connection.abort();
        fixture.result(connection.closed());
        awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        releaseFactory.countDown();

        awaitTrue(disposed::get);
        softly.assertThat(handled).isFalse();
        awaitTrue(() -> server.resourceUsage(Resource.FACTORY_TASKS).current() == 0);
        softly.assertAll();
    }

    @Test
    void tlsHandshakeFailureForAnUntrustedServerIsReportedAtTheSecurityStage()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(true));
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder()
                .security(NettySecurity.tls(TlsTestSupport.stranger()))
                .build();

        final PreparationFailure clientFailure =
                failureOf(AppFixture.completionOf(client.connect(AppFixture.loopback(listener))));
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        softly.assertThat(clientFailure.stage()).isEqualTo(PreparationStage.SECURITY);
        softly.assertThat(clientFailure.cause()).isInstanceOf(SSLException.class);
        softly.assertThat(serverFailure).isNotNull();
        softly.assertThat(serverFailure.stage()).isEqualTo(PreparationStage.SECURITY);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        softly.assertAll();
    }

    @Test
    void tlsHostNameVerificationFailureIsReportedAtTheSecurityStage()
            throws InterruptedException, ExecutionException, TimeoutException, UnknownHostException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(true));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final InetSocketAddress wrongName = new InetSocketAddress(
                InetAddress.getByAddress("wrong.example.invalid", new byte[] {127, 0, 0, 1}),
                ((InetSocketAddress) listener.localAddress()).getPort());

        final PreparationFailure failure = failureOf(
                AppFixture.completionOf(fixture.clientBuilder().build().connect(wrongName)));

        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.SECURITY);
        softly.assertThat(failure.cause()).isInstanceOf(SSLException.class);
        softly.assertAll();
    }

    @Test
    void aPlaintextClientNeverTalksToATlsServerAndFailsWithoutFallingBackToPlaintext()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture tlsFixture = closeables.track(fixture(true));
        final AppFixture plainFixture = closeables.track(fixture(false));
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NettyStrandServer server = tlsFixture
                .serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);

        final PreparationFailure clientFailure = failureOf(
                AppFixture.completionOf(plainFixture.clientBuilder().build().connect(AppFixture.loopback(listener))));
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        softly.assertThat(clientFailure.stage()).isIn(PreparationStage.HELLO, PreparationStage.AUTHENTICATION);
        softly.assertThat(serverFailure).isNotNull();
        softly.assertThat(serverFailure.stage()).isEqualTo(PreparationStage.SECURITY);
        softly.assertAll();
    }

    @Test
    void aTlsClientNeverFallsBackToPlaintextAgainstAPlaintextServer()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture tlsFixture = closeables.track(fixture(true));
        final AppFixture plainFixture = closeables.track(fixture(false));
        final NettyStrandServer server = plainFixture
                .serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);

        final PreparationFailure clientFailure = failureOf(
                AppFixture.completionOf(tlsFixture.clientBuilder().build().connect(AppFixture.loopback(listener))));

        assertThat(clientFailure.stage()).isEqualTo(PreparationStage.SECURITY);
    }

    @Test
    void theClientPreparationDeadlineCountsFromTheConnectCallAndEndsAStuckAuthentication()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(fixture(false));
        final CountDownLatch never = new CountDownLatch(1);
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> {
                    never.await();
                    return AuthenticationResult.accepted("late");
                })
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder()
                .preparationDeadline(Duration.ofMillis(300))
                .build();

        final PreparationFailure clientFailure =
                failureOf(AppFixture.completionOf(client.connect(AppFixture.loopback(listener))));

        assertThat(clientFailure.cause()).isInstanceOf(PreparationDeadlineExceededException.class);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        never.countDown();
    }

    @Test
    void theServerPreparationDeadlineCountsFromTheTcpAcceptAndEndsAStuckAuthentication()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(false));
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
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();

        final CompletableFuture<NettyStrandConnection> attempt =
                AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        softly.assertThat(serverFailure).isNotNull();
        softly.assertThat(serverFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        softly.assertThat(serverFailure.cause()).isInstanceOf(PreparationDeadlineExceededException.class);
        awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        never.countDown();
        awaitTrue(() -> server.resourceUsage(Resource.AUTHENTICATION_TASKS).current() == 0);
        softly.assertThat(failureOf(attempt).cause()).isNotNull();
        softly.assertAll();
    }

    @Test
    void connectToAClosedPortFailsAtTheConnectionStageAndReturnsTheSlots()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(false));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final InetSocketAddress closedPort = AppFixture.loopback(listener);
        listener.close();
        AppFixture.get(listener.closed());
        final NettyStrandClient client = fixture.clientBuilder().build();

        final PreparationFailure failure = failureOf(AppFixture.completionOf(client.connect(closedPort)));

        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isInstanceOf(ConnectException.class);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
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
        final AppFixture fixture = closeables.track(fixture(false));
        final NettyStrandClient client = fixture.clientBuilder().build();

        final PreparationFailure failure = failureOf(
                AppFixture.completionOf(client.connect(InetSocketAddress.createUnresolved("no-such-host.invalid", 9))));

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
        final AppFixture serverFixture = closeables.track(AppFixture.plain(8, 8, 1));
        final AppFixture clientFixture = closeables.track(fixture(false));
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NettyStrandServer server = serverFixture
                .serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(NettyStrandPreparationFailureTest::request)
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final PreparationFailure clientFailure =
                failureOf(AppFixture.completionOf(client.connect(AppFixture.loopback(listener))));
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
        awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        final NettyStrandConnection again = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        again.abort();
        softly.assertAll();
    }

    private static void request(final IncomingRequest request) {
        request.respond(Status.OK, new byte[0]);
    }

    @Test
    void cancellingTheReturnedStageDoesNotCancelTheConnectionAttempt()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(false));
        final CountDownLatch established = new CountDownLatch(1);
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> {
                    established.countDown();
                    return PreparedHandler.of(r -> {});
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();

        final CompletableFuture<NettyStrandConnection> stage =
                AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));
        stage.cancel(true);

        softly.assertThat(established.await(15, TimeUnit.SECONDS)).isTrue();
        awaitTrue(() -> client.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 0);
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void anAddressThatIsNotTcpIsRejectedAtOnce() throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(fixture(false));
        final NettyStrandClient client = fixture.clientBuilder().build();

        assertThatThrownBy(() -> client.connect(new NonTcpSocketAddress()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aServerThatCannotBeReachedReportsAnUnusedRequestResultOnlyThroughRetainedResults()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(fixture(false));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        connection.abort();
        fixture.result(connection.closed());

        final RequestResult rejected =
                fixture.result(connection.request(Request.of(TYPE, bytes("x"))).result());

        assertThat(rejected.status()).isEqualTo(Status.UNAVAILABLE);
    }

    @Test
    void aPreparationDeadlineThatHasAlreadyPassedFailsAtTheConnectionStage()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(false));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client =
                fixture.clientBuilder().preparationDeadline(Duration.ofNanos(1)).build();

        final PreparationFailure failure =
                failureOf(AppFixture.completionOf(client.connect(AppFixture.loopback(listener))));

        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isInstanceOf(PreparationDeadlineExceededException.class);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        softly.assertAll();
    }

    @Test
    void aFactoryThatReturnsNothingIsAFactoryStageFailure()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(false));
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> null)
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);

        AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final PreparationFailure failure = serverFailures.poll(15, TimeUnit.SECONDS);

        softly.assertThat(failure).isNotNull();
        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
        softly.assertThat(failure.cause()).isInstanceOf(IllegalStateException.class);
        softly.assertAll();
    }

    @Test
    void thePeerEndedDuringPreparationIsKeptAsTheCloseNotice()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(false));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.rejected())
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);

        final PreparationFailure failure = failureOf(
                AppFixture.completionOf(fixture.clientBuilder().build().connect(AppFixture.loopback(listener))));

        softly.assertThat(failure.cause()).isInstanceOfSatisfying(ConnectionEndedException.class, cause -> {
            final CloseNotice notice = cause.notice();
            softly.assertThat(notice.kind()).isEqualTo(Kind.ERROR_CLOSE);
            softly.assertThat(notice.errorCode()).isEqualTo(7);
            softly.assertThat(notice.sender()).hasValue(Sender.PEER);
        });
        softly.assertAll();
    }
}
