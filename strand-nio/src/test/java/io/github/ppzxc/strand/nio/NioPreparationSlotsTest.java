package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
class NioPreparationSlotsTest extends NioTestFixture {
    @Test
    void anExecutorThatRejectsTheAuthenticationTaskFailsThePreparationAtThatStage()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
                final NioStrandServer app = acceptingServer(server)
                        .handler(request -> {})
                        .onConnectionFailure(failures::add)
                        .build();
                final Listener listener = listen(app);

                server.execution().rejectNumber(2);

                final CompletableFuture<NioStrandConnection> stage = clientFixture
                        .clientBuilder()
                        .build()
                        .connect(AppFixtureSupport.loopback(listener))
                        .toCompletableFuture();

                final PreparationFailure failure = Objects.requireNonNull(
                        failures.poll(15, TimeUnit.SECONDS), "authentication failure was not reported");
                softly.assertThat(failure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
                softly.assertThat(failure.cause()).isInstanceOf(RejectedExecutionException.class);
                softly.assertThat(
                                app.resourceUsage(Resource.AUTHENTICATION_TASKS).current())
                        .isZero();
                stage.cancel(true);
            }
        }
        softly.assertAll();
    }

    @Test
    void anExecutorThatRejectsTheFactoryTaskFailsThePreparationAtTheFactoryStage()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
                final NioStrandServer app = server.serverBuilder()
                        .authenticate(c -> {
                            server.execution().rejectNext();
                            return AuthenticationResult.accepted("p");
                        })
                        .handlerFactory(connection -> PreparedHandler.of(request -> {}))
                        .onConnectionFailure(failures::add)
                        .build();
                final Listener listener = listen(app);

                PreparationFailure failure = null;
                for (int attempt = 0; attempt < 50 && failure == null; attempt++) {
                    AppFixtureSupport.get(
                            clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                    failure = failures.poll(500, TimeUnit.MILLISECONDS);
                }
                if (failure == null) {
                    failure = failures.poll(15, TimeUnit.SECONDS);
                }

                final PreparationFailure rejected = Objects.requireNonNull(
                        failure, "실행기가 받은 작업:\n" + server.execution().journal());
                softly.assertThat(rejected.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
                softly.assertThat(rejected.cause()).isInstanceOf(RejectedExecutionException.class);
                softly.assertThat(app.resourceUsage(Resource.FACTORY_TASKS).current())
                        .isZero();
            }
        }
        softly.assertAll();
    }

    @Test
    void preparationTaskSlotsBoundBlockedAuthenticationsAndFactories()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = new AppFixture.Builder()
                .preparation(settings -> settings.tasks(1, 1))
                .plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CountDownLatch hold = new CountDownLatch(1);
                final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
                final NioStrandServer app = server.serverBuilder()
                        .authenticate(credentials -> {
                            hold.await();
                            return AuthenticationResult.accepted("p");
                        })
                        .handler(request -> {})
                        .onConnectionFailure(failures::add)
                        .build();
                final Listener listener = listen(app);
                final NioStrandClient client = clientFixture.clientBuilder().build();
                final CompletableFuture<NioStrandConnection> first =
                        client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture();
                awaitTrue(() -> app.resourceUsage(Resource.AUTHENTICATION_TASKS).current() == 1);

                final CompletableFuture<NioStrandConnection> second =
                        client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture();
                final PreparationFailure failure = Objects.requireNonNull(
                        failures.poll(15, TimeUnit.SECONDS), "authentication reservation failure was not reported");

                softly.assertThat(failure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
                softly.assertThat(failure.cause())
                        .isInstanceOfSatisfying(
                                ResourceExhaustedException.class,
                                exhausted -> softly.assertThat(exhausted.resource())
                                        .isEqualTo(Resource.AUTHENTICATION_TASKS));
                hold.countDown();
                AppFixtureSupport.get(first).abort();
                second.cancel(true);
            }
        }
        softly.assertAll();
    }

    @Test
    void factoryTaskSlotsBoundBlockedFactories()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = new AppFixture.Builder()
                .preparation(settings -> settings.tasks(2, 1))
                .plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CountDownLatch hold = new CountDownLatch(1);
                final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
                final NioStrandServer app = acceptingServer(server)
                        .handlerFactory(connection -> {
                            hold.await();
                            return PreparedHandler.of(request -> {});
                        })
                        .onConnectionFailure(failures::add)
                        .build();
                final Listener listener = listen(app);
                final NioStrandClient client = clientFixture.clientBuilder().build();
                final NioStrandConnection first =
                        AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));
                awaitTrue(() -> app.resourceUsage(Resource.FACTORY_TASKS).current() == 1);

                final NioStrandConnection second =
                        AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));
                final PreparationFailure failure = Objects.requireNonNull(
                        failures.poll(15, TimeUnit.SECONDS), "factory reservation failure was not reported");

                softly.assertThat(failure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
                softly.assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
                hold.countDown();
                first.abort();
                second.abort();
            }
        }
        softly.assertAll();
    }

    @Test
    void preparingConnectionSlotsAreCountedSeparatelyFromTotalConnections()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = new AppFixture.Builder()
                .preparation(settings -> settings.connections(1))
                .plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CountDownLatch hold = new CountDownLatch(1);
                final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
                final NioStrandServer app = server.serverBuilder()
                        .authenticate(credentials -> {
                            hold.await();
                            return AuthenticationResult.accepted("p");
                        })
                        .handler(request -> {})
                        .onConnectionFailure(failures::add)
                        .build();
                final Listener listener = listen(app);
                final NioStrandClient client = clientFixture.clientBuilder().build();
                final CompletableFuture<NioStrandConnection> first =
                        client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture();
                awaitTrue(
                        () -> app.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 1);

                final CompletableFuture<NioStrandConnection> second =
                        client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture();
                final PreparationFailure failure = Objects.requireNonNull(
                        failures.poll(15, TimeUnit.SECONDS), "preparation-slot failure was not reported");

                softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
                softly.assertThat(failure.cause())
                        .isInstanceOfSatisfying(
                                ResourceExhaustedException.class,
                                exhausted -> softly.assertThat(exhausted.resource())
                                        .isEqualTo(Resource.PREPARING_CONNECTIONS));
                second.cancel(true);
                hold.countDown();
                AppFixtureSupport.get(first).abort();

                awaitTrue(
                        () -> app.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 0);
            }
        }
        softly.assertAll();
    }

    @Test
    void requiredProgressSpaceIsReservedFromTheOwnerBudgetAndRefusesTheConnectionWhenItIsShort()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = new AppFixture.Builder()
                .owner(settings -> settings.progressConnections(1))
                .plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
                final NioStrandServer app = acceptingServer(server)
                        .handler(request -> {})
                        .onConnectionFailure(failures::add)
                        .build();
                final Listener listener = listen(app);
                final NioStrandClient client = clientFixture.clientBuilder().build();
                final NioStrandConnection first =
                        AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));

                final CompletableFuture<NioStrandConnection> second =
                        client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture();
                final PreparationFailure failure = Objects.requireNonNull(
                        failures.poll(15, TimeUnit.SECONDS), "progress-space failure was not reported");

                softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
                softly.assertThat(failure.cause())
                        .isInstanceOfSatisfying(
                                ResourceExhaustedException.class,
                                exhausted -> softly.assertThat(exhausted.resource())
                                        .isEqualTo(Resource.FRAME_ASSEMBLY_BYTES));

                second.cancel(true);
                softly.assertThat(app.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                        .isEqualTo(1);
                softly.assertThat(app.resourceUsage(Resource.PREPARING_CONNECTIONS)
                                .current())
                        .isIn(0L, 1L);
                first.abort();
            }
        }
        softly.assertAll();
    }
}
