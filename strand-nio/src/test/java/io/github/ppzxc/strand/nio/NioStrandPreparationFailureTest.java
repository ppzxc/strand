package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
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
class NioStrandPreparationFailureTest extends NioTestFixture {
    @Test
    void listenFailureIsAnAsynchronousFailureOfTheStage()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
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
    }

    @Test
    void listenSucceedsAtBindingWithoutAnyConnectionAndReportsTheBoundAddress()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .handler(r -> {})
                    .build();

            final Listener listener = listen(server);

            assertThat(((InetSocketAddress) listener.localAddress()).getPort()).isPositive();
            listener.close();
            listener.close();
        }
    }

    @Test
    void rejectedCredentialsFailBothSidesAtTheAuthenticationStageWithoutLeakingTheSecret()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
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

            final PreparationFailure clientFailure = failureOf(
                    client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture());
            final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
            awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
            final ResourceUsage clientUsage = client.resourceUsage(Resource.PREPARING_CONNECTIONS);
            final ResourceUsage serverUsage = server.resourceUsage(Resource.AUTHENTICATION_TASKS);
            Assertions.assertAll(
                    () -> assertThat(clientFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION),
                    () -> assertThat(serverFailure).isNotNull(),
                    () -> assertThat(serverFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION),
                    () -> assertThat(serverFailure.cause()).isInstanceOf(AuthenticationRejectedException.class),
                    () -> assertThat(serverFailure.remoteAddress()).isInstanceOf(InetSocketAddress.class),
                    () -> Assertions.assertTrue(secretIsAbsent(clientFailure.cause()), "클라이언트 오류에 인증 비밀값이 없어야 한다"),
                    () -> Assertions.assertTrue(secretIsAbsent(serverFailure.cause()), "서버 오류에 인증 비밀값이 없어야 한다"),
                    () -> assertThat(clientFailure.toString()).doesNotContain(SECRET),
                    () -> assertThat(Credentials.of("BEARER", bytes(SECRET)).toString())
                            .doesNotContain(SECRET),
                    () -> Assertions.assertEquals(0L, clientUsage.current(), "클라이언트 준비 예약은 반환되어야 한다"),
                    () -> Assertions.assertEquals(0L, serverUsage.current(), "서버 인증 예약은 반환되어야 한다"));
        }
    }

    @Test
    void aVerifierThatThrowsIsAPreparationFailureWithThatCause()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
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
                    .connect(AppFixtureSupport.loopback(listener))
                    .toCompletableFuture());
            final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

            Assertions.assertAll(() -> {
                assertThat(clientFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
                assertThat(serverFailure).isNotNull();
                assertThat(serverFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
                assertThat(serverFailure.cause()).isSameAs(boom);
            });
        }
    }

    @Test
    void anUnavailableAuthenticationServiceFailsThePreparation()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
            final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(credentials -> AuthenticationResult.unavailable())
                    .handler(r -> {})
                    .onConnectionFailure(serverFailures::add)
                    .build();
            final Listener listener = listen(server);

            final PreparationFailure clientFailure = failureOf(fixture.clientBuilder()
                    .build()
                    .connect(AppFixtureSupport.loopback(listener))
                    .toCompletableFuture());

            final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

            Assertions.assertAll(() -> {
                assertThat(clientFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
                assertThat(serverFailure).isNotNull();
            });
        }
    }

    @Test
    void aFactoryFailureIsReportedAtTheFactoryStage()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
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

            final NioStrandConnection connection =
                    AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));
            final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);
            final CloseNotice closeNotice = fixture.result(connection.closed());

            Assertions.assertAll(() -> {
                assertThat(serverFailure).isNotNull();
                assertThat(serverFailure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
                assertThat(serverFailure.cause()).isSameAs(boom);
                assertThat(closeNotice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
            });
            awaitTrue(() -> server.resourceUsage(Resource.FACTORY_TASKS).current() == 0);
        }
    }

    @Test
    void aFactoryResultThatCouldNotBeActivatedIsDisposedAndNeverHandlesRequests()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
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
            final NioStrandConnection connection = AppFixtureSupport.get(
                    fixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
            if (!factoryEntered.await(15, TimeUnit.SECONDS)) {
                throw new AssertionError("handler factory did not start");
            }

            connection.abort();
            fixture.result(connection.closed());
            awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
            releaseFactory.countDown();

            awaitTrue(disposed::get);
            assertThat(handled).isFalse();
            awaitTrue(() -> server.resourceUsage(Resource.FACTORY_TASKS).current() == 0);
        }
    }
}
