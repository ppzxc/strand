package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLException;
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
class NioPreparationSecurityTest extends NioTestFixture {
    @Test
    void tlsHandshakeFailureForAnUntrustedServerIsReportedAtTheSecurityStage()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(true)) {
            final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .handler(r -> {})
                    .onConnectionFailure(serverFailures::add)
                    .build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder()
                    .security(AppFixtureFactory.strangerSecurity())
                    .build();

            final PreparationFailure clientFailure = failureOf(
                    client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture());
            final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

            Assertions.assertAll(() -> {
                assertThat(clientFailure.stage()).isEqualTo(PreparationStage.SECURITY);
                assertThat(clientFailure.cause()).isInstanceOf(SSLException.class);
                assertThat(serverFailure).isNotNull();
                assertThat(serverFailure.stage()).isEqualTo(PreparationStage.SECURITY);
            });
            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        }
    }

    @Test
    void tlsHostNameVerificationFailureIsReportedAtTheSecurityStage()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(true)) {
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

            Assertions.assertAll(() -> {
                assertThat(failure.stage()).isEqualTo(PreparationStage.SECURITY);
                assertThat(failure.cause()).isInstanceOf(SSLException.class);
            });
        }
    }

    @Test
    void aPlaintextClientNeverTalksToATlsServerAndFailsWithoutFallingBackToPlaintext()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture tlsFixture = fixture(true)) {
            try (final AppFixture plainFixture = fixture(false)) {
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
                        .connect(AppFixtureSupport.loopback(listener))
                        .toCompletableFuture());
                final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

                Assertions.assertAll(() -> {
                    assertThat(clientFailure.stage()).isIn(PreparationStage.HELLO, PreparationStage.AUTHENTICATION);
                    assertThat(serverFailure).isNotNull();
                    assertThat(serverFailure.stage()).isEqualTo(PreparationStage.SECURITY);
                });
            }
        }
    }

    @Test
    void aTlsClientNeverFallsBackToPlaintextAgainstAPlaintextServer()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture tlsFixture = fixture(true)) {
            try (final AppFixture plainFixture = fixture(false)) {
                final NioStrandServer server = plainFixture
                        .serverBuilder()
                        .authenticate(c -> AuthenticationResult.accepted("p"))
                        .handler(r -> {})
                        .build();
                final Listener listener = listen(server);

                final PreparationFailure clientFailure = failureOf(tlsFixture
                        .clientBuilder()
                        .build()
                        .connect(AppFixtureSupport.loopback(listener))
                        .toCompletableFuture());

                assertThat(clientFailure.stage()).isEqualTo(PreparationStage.SECURITY);
            }
        }
    }
}
