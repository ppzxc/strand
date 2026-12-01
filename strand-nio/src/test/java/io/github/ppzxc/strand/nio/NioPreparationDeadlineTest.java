package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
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
class NioPreparationDeadlineTest extends NioTestFixture {
    @Test
    void theClientPreparationDeadlineCountsFromTheConnectCallAndEndsAStuckAuthentication()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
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

            final PreparationFailure clientFailure = failureOf(
                    client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture());

            assertThat(clientFailure.cause()).isInstanceOf(PreparationDeadlineExceededException.class);
            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
            never.countDown();
        }
    }

    @Test
    void theServerPreparationDeadlineCountsFromTheTcpAcceptAndEndsAStuckAuthentication()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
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
                    client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture();
            final PreparationFailure serverFailure = serverFailures.poll(15, TimeUnit.SECONDS);

            awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
            never.countDown();
            awaitTrue(() -> server.resourceUsage(Resource.AUTHENTICATION_TASKS).current() == 0);
            final Throwable clientFailure = failureOf(attempt).cause();
            Assertions.assertAll(() -> {
                assertThat(serverFailure).isNotNull();
                assertThat(serverFailure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
                assertThat(serverFailure.cause()).isInstanceOf(PreparationDeadlineExceededException.class);
                assertThat(clientFailure).isNotNull();
            });
        }
    }

    @Test
    void aPreparationDeadlineThatHasAlreadyPassedFailsAtTheConnectionStage()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = fixture(false)) {
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .handler(r -> {})
                    .build();
            final Listener listener = listen(server);
            final NioStrandClient client = fixture.clientBuilder()
                    .preparationDeadline(Duration.ofNanos(1))
                    .build();

            final PreparationFailure failure = failureOf(
                    client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture());

            Assertions.assertAll(() -> {
                assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
                assertThat(failure.cause())
                        .isInstanceOf(SocketTimeoutException.class)
                        .hasCauseInstanceOf(TimeoutException.class);
            });
            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        }
    }
}
