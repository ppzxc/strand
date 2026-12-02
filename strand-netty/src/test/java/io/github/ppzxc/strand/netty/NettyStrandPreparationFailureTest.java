package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.CloseNotice.Kind;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import java.net.BindException;
import java.net.InetAddress;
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
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NettyStrandPreparationFailureTest extends NettyStrandPreparationFailureWork2 {
    static final class NonTcpSocketAddress extends SocketAddress {
        private static final long serialVersionUID = 1L;
    }

    @Test
    void anAddressThatIsNotTcpIsRejectedAtOnce() throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(fixture(false));
        final NettyStrandClient client = fixture.clientBuilder().build();

        assertThatThrownBy(() -> client.connect(new NonTcpSocketAddress()))
                .isInstanceOf(IllegalArgumentException.class);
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
}
