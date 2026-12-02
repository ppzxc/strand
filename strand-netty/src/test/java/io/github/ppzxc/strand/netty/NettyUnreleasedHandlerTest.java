package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyUnreleasedHandlerTest {

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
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

    private final class Scenario {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch factoryEntered = new CountDownLatch(1);
        final CountDownLatch releaseFactory = new CountDownLatch(1);
        final AtomicInteger disposals = new AtomicInteger();
        final NettyStrandServer app;
        final NettyStrandConnection clientConnection;

        Scenario() throws InterruptedException, ExecutionException, TimeoutException {
            app = server.serverBuilder()
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .handlerFactory(connection -> {
                        factoryEntered.countDown();
                        releaseFactory.await();
                        return PreparedHandler.of(request -> {}, disposals::incrementAndGet);
                    })
                    .build();
            final Listener listener = AppFixture.get(app.listen(AppFixture.anyLoopback()));
            closeables.track(listener::close);
            clientConnection =
                    AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
            assertThat(factoryEntered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                    .isTrue();
            clientConnection.abort();
            awaitTrue(() -> app.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        }

        void returnFactoryWhileExecutorRejects() {
            server.rejectExecutorTasks();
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

    private static Thread caller(
            final CountDownLatch start, final UnreleasedHandler unreleased, final AtomicInteger winners) {
        final Thread thread = new Thread(() -> {
            try {
                start.await();
            } catch (InterruptedException e) {
                return;
            }
            if (claim(unreleased).isPresent()) {
                winners.incrementAndGet();
            }
        });
        thread.start();
        return thread;
    }

    private static Optional<PreparedHandler> claim(final UnreleasedHandler handler) {
        return handler.claim();
    }

    private static void disposeTwice(final Optional<PreparedHandler> claimed) {
        final PreparedHandler handler = claimed.get();
        handler.dispose();
        handler.dispose();
    }

    @Test
    void aRejectedDisposalIsKeptForTheAppWithItsReservationAndNeverRunsOnTheTransportThread()
            throws InterruptedException, ExecutionException, TimeoutException {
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
    void claimTransfersOwnershipOnceReturnsTheReservationAndTheAppDisposesOnce()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final Scenario scenario = new Scenario();
        scenario.returnFactoryWhileExecutorRejects();
        awaitTrue(() -> scenario.unreleasedHandlerCount() == 1);
        final UnreleasedHandler unreleased = scenario.unreleasedHandler();

        final Optional<PreparedHandler> claimed = claim(unreleased);

        softly.assertThat(claimed).isPresent();
        softly.assertThat(claim(unreleased)).isEmpty();
        softly.assertThat(scenario.unreleasedHandlerCount()).isZero();
        softly.assertThat(scenario.factoryTaskCount()).isZero();
        disposeTwice(claimed);
        softly.assertThat(scenario.disposals).hasValue(1);
        softly.assertAll();
    }

    @Test
    void concurrentClaimsTransferTheOwnershipToExactlyOneCaller()
            throws InterruptedException, ExecutionException, TimeoutException {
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
            threads.add(caller(start, unreleased, winners));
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
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch factoryEntered = new CountDownLatch(1);
        final CountDownLatch releaseFactory = new CountDownLatch(1);
        final CountDownLatch disposalEntered = new CountDownLatch(1);
        final CountDownLatch releaseDisposal = new CountDownLatch(1);
        final NettyStrandServer app = server.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> {
                    factoryEntered.countDown();
                    releaseFactory.await();
                    return PreparedHandler.of(request -> {}, () -> {
                        disposalEntered.countDown();
                        try {
                            releaseDisposal.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    });
                })
                .build();
        final Listener listener = AppFixture.get(app.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        softly.assertThat(factoryEntered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
        connection.abort();
        awaitTrue(() -> app.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);

        releaseFactory.countDown();

        softly.assertThat(disposalEntered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
        softly.assertThat(app.resourceUsage(Resource.FACTORY_TASKS).current()).isEqualTo(1);
        softly.assertThat(app.unreleasedHandlers()).isEmpty();
        releaseDisposal.countDown();
        awaitTrue(() -> app.resourceUsage(Resource.FACTORY_TASKS).current() == 0);
        softly.assertAll();
    }
}
