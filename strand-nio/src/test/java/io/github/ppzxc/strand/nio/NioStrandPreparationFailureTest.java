package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.net.BindException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import javax.net.ssl.SSLException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class NioStrandPreparationFailureTest {

    private static final String SECRET = "TOP-SECRET-TOKEN";

    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (final AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private AppFixture fixture(final boolean tls) throws Exception {
        final AppFixture fixture = tls ? AppFixture.tls() : AppFixture.plain();
        closeables.add(fixture);
        return fixture;
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private Listener listen(final NioStrandServer server) throws Exception {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.add(listener::close);
        return listener;
    }

    private static PreparationFailure failureOf(final CompletableFuture<?> stage) throws Exception {
        try {
            stage.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof java.util.concurrent.CompletionException) {
                cause = cause.getCause();
            }
            assertThat(cause).isInstanceOf(PreparationFailedException.class);
            return ((PreparationFailedException) cause).failure();
        }
        throw new AssertionError("연결이 성공했다");
    }

    private static void awaitTrue(final BooleanSupplier condition) throws Exception {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            Thread.sleep(10);
        }
    }

    private static void assertNoSecret(final Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage())).doesNotContain(SECRET);
            assertThat(t.toString()).doesNotContain(SECRET);
        }
    }

    @Test
    void listenFailureIsAnAsynchronousFailureOfTheStage() throws Exception {
        final AppFixture fixture = fixture(false);
        final NioStrandServer first = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = listen(first);
        final NioStrandServer second = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();

        final CompletableFuture<Listener> stage =
                second.listen(listener.localAddress()).toCompletableFuture();

        assertThatThrownBy(() -> stage.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(BindException.class);
    }

    @Test
    void listenSucceedsAtBindingWithoutAnyConnectionAndReportsTheBoundAddress() throws Exception {
        final AppFixture fixture = fixture(false);
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();

        final Listener listener = listen(server);

        assertThat(((InetSocketAddress) listener.localAddress()).getPort()).isPositive();
        listener.close();
        listener.close();
    }

    @Test
    void rejectedCredentialsFailBothSidesAtTheAuthenticationStageWithoutLeakingTheSecret() throws Exception {
        final AppFixture fixture = fixture(false);
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.rejected())
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);
        final NioStrandClient client = fixture.clientBuilder()
                .credentials(Credentials.of("BEARER", bytes(SECRET)))
                .build();

        final PreparationFailure clientFailure =
                failureOf(client.connect(AppFixture.loopback(listener)).toCompletableFuture());
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        assertThat(clientFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        assertThat(serverFailure).isNotNull();
        assertThat(serverFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        assertThat(serverFailure.cause()).isInstanceOf(AuthenticationRejectedException.class);
        assertThat(serverFailure.remoteAddress()).isInstanceOf(InetSocketAddress.class);
        assertNoSecret(clientFailure.cause());
        assertNoSecret(serverFailure.cause());
        assertThat(clientFailure.toString()).doesNotContain(SECRET);
        assertThat(Credentials.of("BEARER", bytes(SECRET)).toString()).doesNotContain(SECRET);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        assertThat(client.resourceUsage(Resource.PREPARING_CONNECTIONS).current())
                .isZero();
        assertThat(server.resourceUsage(Resource.AUTHENTICATION_TASKS).current())
                .isZero();
    }

    @Test
    void aVerifierThatThrowsIsAPreparationFailureWithThatCause() throws Exception {
        final AppFixture fixture = fixture(false);
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final IllegalStateException boom = new IllegalStateException("인증 저장소 오류");
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> {
                    throw boom;
                })
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);

        final PreparationFailure clientFailure = failureOf(fixture.clientBuilder()
                .build()
                .connect(AppFixture.loopback(listener))
                .toCompletableFuture());
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        assertThat(clientFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        assertThat(serverFailure).isNotNull();
        assertThat(serverFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        assertThat(serverFailure.cause()).isSameAs(boom);
    }

    @Test
    void anUnavailableAuthenticationServiceFailsThePreparation() throws Exception {
        final AppFixture fixture = fixture(false);
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.unavailable())
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);

        final PreparationFailure clientFailure = failureOf(fixture.clientBuilder()
                .build()
                .connect(AppFixture.loopback(listener))
                .toCompletableFuture());

        assertThat(clientFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        assertThat(serverFailures.poll(15, TimeUnit.SECONDS)).isNotNull();
    }

    @Test
    void aFactoryFailureIsReportedAtTheFactoryStage() throws Exception {
        final AppFixture fixture = fixture(false);
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final Exception boom = new IOException("상태 생성 실패");
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> {
                    throw boom;
                })
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);
        final NioStrandClient client = fixture.clientBuilder().build();

        final NioStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        assertThat(serverFailure).isNotNull();
        assertThat(serverFailure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
        assertThat(serverFailure.cause()).isSameAs(boom);
        assertThat(fixture.result(connection.closed()).kind())
                .isEqualTo(io.github.ppzxc.strand.api.CloseNotice.Kind.ERROR_CLOSE);
        awaitTrue(() -> server.resourceUsage(Resource.FACTORY_TASKS).current() == 0);
    }

    @Test
    void aFactoryResultThatCouldNotBeActivatedIsDisposedAndNeverHandlesRequests() throws Exception {
        final AppFixture fixture = fixture(false);
        final CountDownLatch factoryEntered = new CountDownLatch(1);
        final CountDownLatch releaseFactory = new CountDownLatch(1);
        final AtomicBoolean disposed = new AtomicBoolean();
        final AtomicBoolean handled = new AtomicBoolean();
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> {
                    factoryEntered.countDown();
                    releaseFactory.await();
                    return PreparedHandler.of(request -> handled.set(true), () -> disposed.set(true));
                })
                .build();
        final Listener listener = listen(server);
        final NioStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        assertThat(factoryEntered.await(15, TimeUnit.SECONDS)).isTrue();

        connection.abort();
        fixture.result(connection.closed());
        awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        releaseFactory.countDown();

        awaitTrue(disposed::get);
        assertThat(handled).isFalse();
        awaitTrue(() -> server.resourceUsage(Resource.FACTORY_TASKS).current() == 0);
    }

    @Test
    void tlsHandshakeFailureForAnUntrustedServerIsReportedAtTheSecurityStage() throws Exception {
        final AppFixture fixture = fixture(true);
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);
        final NioStrandClient client = fixture.clientBuilder()
                .security(NioSecurity.tls(io.github.ppzxc.strand.nio.internal.TestTls.stranger()))
                .build();

        final PreparationFailure clientFailure =
                failureOf(client.connect(AppFixture.loopback(listener)).toCompletableFuture());
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        assertThat(clientFailure.stage()).isEqualTo(PreparationStage.SECURITY);
        assertThat(clientFailure.cause()).isInstanceOf(SSLException.class);
        assertThat(serverFailure).isNotNull();
        assertThat(serverFailure.stage()).isEqualTo(PreparationStage.SECURITY);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
    }

    @Test
    void tlsHostNameVerificationFailureIsReportedAtTheSecurityStage() throws Exception {
        final AppFixture fixture = fixture(true);
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final InetSocketAddress wrongName = new InetSocketAddress(
                InetAddress.getByAddress("wrong.example.invalid", new byte[] {127, 0, 0, 1}),
                ((InetSocketAddress) listener.localAddress()).getPort());

        final PreparationFailure failure =
                failureOf(fixture.clientBuilder().build().connect(wrongName).toCompletableFuture());

        assertThat(failure.stage()).isEqualTo(PreparationStage.SECURITY);
        assertThat(failure.cause()).isInstanceOf(SSLException.class);
    }

    @Test
    void aPlaintextClientNeverTalksToATlsServerAndFailsWithoutFallingBackToPlaintext() throws Exception {
        final AppFixture tlsFixture = fixture(true);
        final AppFixture plainFixture = fixture(false);
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NioStrandServer server = tlsFixture
                .serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);

        final PreparationFailure clientFailure = failureOf(plainFixture
                .clientBuilder()
                .build()
                .connect(AppFixture.loopback(listener))
                .toCompletableFuture());
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        assertThat(clientFailure.stage()).isIn(PreparationStage.HELLO, PreparationStage.AUTHENTICATION);
        assertThat(serverFailure).isNotNull();
        assertThat(serverFailure.stage()).isEqualTo(PreparationStage.SECURITY);
    }

    @Test
    void aTlsClientNeverFallsBackToPlaintextAgainstAPlaintextServer() throws Exception {
        final AppFixture tlsFixture = fixture(true);
        final AppFixture plainFixture = fixture(false);
        final NioStrandServer server = plainFixture
                .serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);

        final PreparationFailure clientFailure = failureOf(tlsFixture
                .clientBuilder()
                .build()
                .connect(AppFixture.loopback(listener))
                .toCompletableFuture());

        assertThat(clientFailure.stage()).isEqualTo(PreparationStage.SECURITY);
    }

    @Test
    void theClientPreparationDeadlineCountsFromTheConnectCallAndEndsAStuckAuthentication() throws Exception {
        final AppFixture fixture = fixture(false);
        final CountDownLatch never = new CountDownLatch(1);
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> {
                    never.await();
                    return AuthenticationResult.accepted("late");
                })
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final NioStrandClient client = fixture.clientBuilder()
                .preparationDeadline(Duration.ofMillis(300))
                .build();

        final PreparationFailure clientFailure =
                failureOf(client.connect(AppFixture.loopback(listener)).toCompletableFuture());

        assertThat(clientFailure.cause()).isInstanceOf(PreparationDeadlineExceededException.class);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        never.countDown();
    }

    @Test
    void theServerPreparationDeadlineCountsFromTheTcpAcceptAndEndsAStuckAuthentication() throws Exception {
        final AppFixture fixture = fixture(false);
        final CountDownLatch never = new CountDownLatch(1);
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NioStrandServer server = fixture.serverBuilder()
                .preparationDeadline(Duration.ofMillis(300))
                .authenticate(credentials -> {
                    never.await();
                    return AuthenticationResult.accepted("late");
                })
                .handler(r -> {})
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);
        final NioStrandClient client = fixture.clientBuilder().build();

        final CompletableFuture<NioStrandConnection> attempt =
                client.connect(AppFixture.loopback(listener)).toCompletableFuture();
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        assertThat(serverFailure).isNotNull();
        assertThat(serverFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        assertThat(serverFailure.cause()).isInstanceOf(PreparationDeadlineExceededException.class);

        awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        never.countDown();
        awaitTrue(() -> server.resourceUsage(Resource.AUTHENTICATION_TASKS).current() == 0);
        assertThat(failureOf(attempt).cause()).isNotNull();
    }

    @Test
    void connectToAClosedPortFailsAtTheConnectionStageAndReturnsTheSlots() throws Exception {
        final AppFixture fixture = fixture(false);
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final InetSocketAddress closedPort = AppFixture.loopback(listener);
        listener.close();
        final NioStrandClient client = fixture.clientBuilder().build();

        final PreparationFailure failure = failureOf(client.connect(closedPort).toCompletableFuture());

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isInstanceOf(ConnectException.class);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        assertThat(client.resourceUsage(Resource.PREPARING_CONNECTIONS).current())
                .isZero();
        assertThat(client.resourceUsage(Resource.FRAME_ASSEMBLY_BYTES).current())
                .isZero();
    }

    @Test
    void anUnresolvableHostFailsAtTheConnectionStageAndReturnsTheResolveSlot() throws Exception {
        final AppFixture fixture = fixture(false);
        final NioStrandClient client = fixture.clientBuilder().build();

        final PreparationFailure failure =
                failureOf(client.connect(InetSocketAddress.createUnresolved("no-such-host.invalid", 9))
                        .toCompletableFuture());

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isInstanceOf(UnknownHostException.class);
        assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current()).isZero();
        assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).highWater()).isEqualTo(1);
    }

    @Test
    void whenConnectionSlotsRunOutTheServerClosesTheSocketAtOnceAndReportsTheLimit() throws Exception {
        final AppFixture serverFixture = AppFixture.plain(8, 8, 1);
        closeables.add(serverFixture);
        final AppFixture clientFixture = fixture(false);
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NioStrandServer server = serverFixture
                .serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> request(r))
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);
        final NioStrandClient client = clientFixture.clientBuilder().build();
        final NioStrandConnection first = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final PreparationFailure clientFailure =
                failureOf(client.connect(AppFixture.loopback(listener)).toCompletableFuture());
        final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

        assertThat(clientFailure.stage()).isIn(PreparationStage.HELLO, PreparationStage.CONNECTION);
        assertThat(serverFailure).isNotNull();
        assertThat(serverFailure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(serverFailure.cause()).isInstanceOf(ResourceExhaustedException.class);
        assertThat(((ResourceExhaustedException) serverFailure.cause()).resource())
                .isIn(Resource.TOTAL_CONNECTIONS, Resource.PREPARING_CONNECTIONS);
        assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).rejections()
                        + server.resourceUsage(Resource.PREPARING_CONNECTIONS).rejections())
                .isGreaterThanOrEqualTo(1);

        first.close();
        clientFixture.result(first.closed());
        awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        final NioStrandConnection again = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        again.abort();
    }

    private static void request(final IncomingRequest request) {
        request.respond(Status.OK, new byte[0]);
    }

    @Test
    void cancellingTheReturnedStageDoesNotCancelTheConnectionAttempt() throws Exception {
        final AppFixture fixture = fixture(false);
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
                client.connect(AppFixture.loopback(listener)).toCompletableFuture();
        stage.cancel(true);

        assertThat(established.await(15, TimeUnit.SECONDS)).isTrue();
        awaitTrue(() -> client.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 0);
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isEqualTo(1);
    }

    @Test
    void anAddressThatIsNotTcpIsRejectedAtOnce() throws Exception {
        final AppFixture fixture = fixture(false);
        final NioStrandClient client = fixture.clientBuilder().build();

        assertThatThrownBy(() -> client.connect(new java.net.SocketAddress() {
                    private static final long serialVersionUID = 1L;
                }))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aServerThatCannotBeReachedReportsAnUnusedRequestResultOnlyThroughRetainedResults() throws Exception {
        final AppFixture fixture = fixture(false);
        final RequestResult rejected;
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final NioStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        connection.abort();
        fixture.result(connection.closed());

        rejected =
                fixture.result(connection.request(Request.of(TYPE, bytes("x"))).result());

        assertThat(rejected.status()).isEqualTo(Status.UNAVAILABLE);
    }

    @Test
    void aPreparationDeadlineThatHasAlreadyPassedFailsAtTheConnectionStage() throws Exception {
        final AppFixture fixture = fixture(false);
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final NioStrandClient client =
                fixture.clientBuilder().preparationDeadline(Duration.ofNanos(1)).build();

        final PreparationFailure failure =
                failureOf(client.connect(AppFixture.loopback(listener)).toCompletableFuture());

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isInstanceOf(java.net.SocketTimeoutException.class);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
    }

    @Test
    void aFactoryThatReturnsNothingIsAFactoryStageFailure() throws Exception {
        final AppFixture fixture = fixture(false);
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> null)
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);

        AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final PreparationFailure failure = serverFailures.poll(15, TimeUnit.SECONDS);

        assertThat(failure).isNotNull();
        assertThat(failure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
        assertThat(failure.cause()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void thePeerEndedDuringPreparationIsKeptAsTheCloseNotice() throws Exception {
        final AppFixture fixture = fixture(false);
        final NioStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.rejected())
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);

        final PreparationFailure failure = failureOf(fixture.clientBuilder()
                .build()
                .connect(AppFixture.loopback(listener))
                .toCompletableFuture());

        assertThat(failure.cause()).isInstanceOf(ConnectionEndedException.class);
        final io.github.ppzxc.strand.api.CloseNotice notice = ((ConnectionEndedException) failure.cause()).notice();
        assertThat(notice.kind()).isEqualTo(io.github.ppzxc.strand.api.CloseNotice.Kind.ERROR_CLOSE);
        assertThat(notice.errorCode()).isEqualTo(7);
        assertThat(notice.sender()).hasValue(io.github.ppzxc.strand.api.CloseNotice.Sender.PEER);
    }
}
