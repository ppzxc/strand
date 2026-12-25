package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.Resource;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class NioUnreleasedHandlerTest {
    private final List<Runnable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        for (final Runnable closeable : closeables) {
            closeable.run();
        }
    }

    private static void awaitTrue(final BooleanSupplier condition)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            TimeUnit.MILLISECONDS.sleep(10);
        }
    }

    private final class Scenario {
        final AppFixture server = track(AppFixtureFactory.plain());
        final AppFixture clientFixture = track(AppFixtureFactory.plain());
        final CountDownLatch factoryEntered = new CountDownLatch(1);
        final CountDownLatch releaseFactory = new CountDownLatch(1);
        final AtomicInteger disposals = new AtomicInteger();
        final NioStrandServer app;
        final NioStrandConnection clientConnection;

        Scenario() throws IOException, InterruptedException, ExecutionException, TimeoutException {
            this(builder -> {});
        }

        Scenario(final Consumer<NioStrandServer.Builder> tuning)
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final NioStrandServer.Builder builder = server.serverBuilder()
                    .executor(server.execution().application())
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .handlerFactory(connection -> {
                        factoryEntered.countDown();
                        releaseFactory.await();
                        return PreparedHandler.of(request -> {}, disposals::incrementAndGet);
                    });
            tuning.accept(builder);
            app = builder.build();
            final Listener listener = AppFixtureSupport.get(app.listen(AppFixtureSupport.anyLoopback()));
            closeables.add(listener::close);
            clientConnection = AppFixtureSupport.get(
                    clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
            assertThat(factoryEntered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                    .isTrue();
            clientConnection.abort();
            awaitTrue(() -> app.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        }

        void returnFactoryWhileExecutorRejects() {
            server.execution().rejectAll();
            returnFactory();
        }

        void returnFactory() {
            releaseFactory.countDown();
        }

        int unreleasedHandlerCount() {
            return app.unreleasedHandlers().size();
        }

        UnreleasedHandler unreleasedHandler() {
            return app.unreleasedHandlers().get(0);
        }

        long factoryTaskCount() {
            return app.resourceUsage(Resource.FACTORY_TASKS).current();
        }
    }

    private static Optional<PreparedHandler> claim(final UnreleasedHandler handler) {
        return handler.claim();
    }

    private static void disposeTwice(final Optional<PreparedHandler> claimed) {
        final PreparedHandler handler = claimed.get();
        handler.dispose();
        handler.dispose();
    }

    @CanIgnoreReturnValue
    private AppFixture track(final AppFixture fixture) {
        closeables.add(fixture::close);
        return fixture;
    }

    @Test
    void aRejectedDisposalIsKeptForTheAppWithItsReservationAndNeverRunsOnTheTransportThread()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Scenario scenario = new Scenario();

        scenario.returnFactoryWhileExecutorRejects();

        awaitTrue(() -> scenario.unreleasedHandlerCount() == 1);

        softly.assertThat(scenario.disposals).hasValue(0);
        softly.assertThat(scenario.factoryTaskCount()).isEqualTo(1);

        softly.assertThat(scenario.unreleasedHandlerCount()).isEqualTo(1);
        softly.assertThat(scenario.factoryTaskCount()).isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void aHandlerThatComesBackAfterTheConnectionEndedIsDisposedOnTheOnlyAppThread()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Executor single = AppFixtureSupport.singleThread(closeables);
        final Scenario scenario = new Scenario(builder -> builder.executor(single));

        scenario.returnFactory();

        awaitTrue(() -> scenario.factoryTaskCount() == 0);
        softly.assertThat(scenario.disposals).hasValue(1);
        softly.assertThat(scenario.unreleasedHandlerCount()).isZero();
        softly.assertAll();
    }

    @Test
    void claimTransfersOwnershipOnceReturnsTheReservationAndTheAppDisposesOnce()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Scenario scenario = new Scenario();
        scenario.returnFactoryWhileExecutorRejects();
        awaitTrue(() -> scenario.unreleasedHandlerCount() == 1);
        final UnreleasedHandler unreleased = scenario.unreleasedHandler();

        final Optional<PreparedHandler> claimed = claim(unreleased);

        final boolean hasClaimed = claimed.isPresent();
        softly.assertThat(hasClaimed).isTrue();
        softly.assertThat(claim(unreleased)).isEmpty();
        softly.assertThat(scenario.unreleasedHandlerCount()).isZero();
        softly.assertThat(scenario.factoryTaskCount()).isZero();
        claimed.ifPresent(handler -> {
            disposeTwice(claimed);
            softly.assertThat(scenario.disposals).hasValue(1);
        });
        softly.assertAll();
    }

    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    @Test
    void concurrentClaimsTransferTheOwnershipToExactlyOneCaller()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Scenario scenario = new Scenario();
        scenario.returnFactoryWhileExecutorRejects();
        awaitTrue(() -> scenario.unreleasedHandlerCount() == 1);
        final UnreleasedHandler unreleased = scenario.unreleasedHandler();
        final int callers = 8;
        final CountDownLatch start = new CountDownLatch(1);
        final AtomicInteger winners = new AtomicInteger();
        final List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            final Thread thread = new Thread(() -> {
                Worker.claimAfterStart(start, unreleased, winners);
            });
            thread.start();
            threads.add(thread);
        }
        start.countDown();
        for (final Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        }

        softly.assertThat(winners).hasValue(1);
        softly.assertThat(scenario.factoryTaskCount()).isZero();
        softly.assertAll();
    }

    @Test
    void anAcceptedDisposalThatNeverReturnsKeepsTheSlotAndIsNotListedAsUnreleased()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture server = AppFixtureFactory.plain()) {
            try (AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CountDownLatch factoryEntered = new CountDownLatch(1);
                final CountDownLatch releaseFactory = new CountDownLatch(1);
                final CountDownLatch disposalEntered = new CountDownLatch(1);
                final CountDownLatch releaseDisposal = new CountDownLatch(1);
                final NioStrandServer app = server.serverBuilder()
                        .authenticate(c -> AuthenticationResult.accepted("p"))
                        .handlerFactory(connection -> {
                            factoryEntered.countDown();
                            releaseFactory.await();
                            return PreparedHandler.of(request -> {}, () -> {
                                disposalEntered.countDown();
                                Worker.awaitRelease(releaseDisposal);
                            });
                        })
                        .build();
                final Listener listener = AppFixtureSupport.get(app.listen(AppFixtureSupport.anyLoopback()));
                closeables.add(listener::close);
                final NioStrandConnection connection = AppFixtureSupport.get(
                        clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
                AppFixtureSupport.awaitOrFail(
                        factoryEntered, AppFixture.WAIT_SECONDS, TimeUnit.SECONDS, "handler factory did not start");
                connection.abort();
                awaitTrue(() -> app.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);

                releaseFactory.countDown();

                final boolean disposalStarted = disposalEntered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
                softly.assertThat(disposalStarted).isTrue();
                softly.assertThat(app.resourceUsage(Resource.FACTORY_TASKS).current())
                        .isEqualTo(1);
                softly.assertThat(app.unreleasedHandlers()).isEmpty();
                releaseDisposal.countDown();
                Worker.awaitDisposalIfStarted(disposalStarted, app);
                softly.assertAll();
            }
        }
    }

    private static final class Worker {
        static void claimAfterStart(
                final CountDownLatch start, final UnreleasedHandler handler, final AtomicInteger winners) {
            boolean ready = true;
            try {
                start.await();
            } catch (InterruptedException ignored) {
                ready = false;
            }
            if (ready && claim(handler).isPresent()) {
                winners.incrementAndGet();
            }
        }

        static void awaitRelease(final CountDownLatch latch) {
            try {
                latch.await();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }

        static void awaitDisposalIfStarted(final boolean started, final NioStrandServer app)
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            if (started) {
                awaitTrue(() -> app.resourceUsage(Resource.FACTORY_TASKS).current() == 0);
            }
        }
    }
}
