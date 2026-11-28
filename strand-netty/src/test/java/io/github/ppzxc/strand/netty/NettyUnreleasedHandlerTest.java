package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyUnreleasedHandlerTest {

    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (final AutoCloseable closeable : closeables) {
            closeable.close();
        }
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

    private final class Scenario {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch factoryEntered = new CountDownLatch(1);
        final CountDownLatch releaseFactory = new CountDownLatch(1);
        final AtomicInteger disposals = new AtomicInteger();
        final NettyStrandServer app;
        final NettyStrandConnection clientConnection;

        Scenario() throws Exception {
            app = server.serverBuilder()
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .handlerFactory(connection -> {
                        factoryEntered.countDown();
                        releaseFactory.await();
                        return PreparedHandler.of(request -> {}, disposals::incrementAndGet);
                    })
                    .build();
            final Listener listener = AppFixture.get(app.listen(AppFixture.anyLoopback()));
            closeables.add(listener::close);
            clientConnection =
                    AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
            assertThat(factoryEntered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                    .isTrue();
            clientConnection.abort();
            awaitTrue(() -> app.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        }

        void returnFactoryWhileExecutorRejects() {
            server.executor.rejecting = true;
            releaseFactory.countDown();
        }
    }

    private AppFixture track(final AppFixture fixture) {
        closeables.add(fixture);
        return fixture;
    }

    @Test
    void aRejectedDisposalIsKeptForTheAppWithItsReservationAndNeverRunsOnTheTransportThread() throws Exception {
        final Scenario scenario = new Scenario();

        scenario.returnFactoryWhileExecutorRejects();

        awaitTrue(() -> scenario.app.unreleasedHandlers().size() == 1);
        assertThat(scenario.disposals).hasValue(0);
        assertThat(scenario.app.resourceUsage(Resource.FACTORY_TASKS).current()).isEqualTo(1);
        assertThat(scenario.app.unreleasedHandlers()).hasSize(1);
        assertThat(scenario.app.resourceUsage(Resource.FACTORY_TASKS).current()).isEqualTo(1);
    }

    @Test
    void claimTransfersOwnershipOnceReturnsTheReservationAndTheAppDisposesOnce() throws Exception {
        final Scenario scenario = new Scenario();
        scenario.returnFactoryWhileExecutorRejects();
        awaitTrue(() -> scenario.app.unreleasedHandlers().size() == 1);
        final UnreleasedHandler unreleased = scenario.app.unreleasedHandlers().get(0);

        final Optional<PreparedHandler> claimed = unreleased.claim();

        assertThat(claimed).isPresent();
        assertThat(unreleased.claim()).isEmpty();
        assertThat(scenario.app.unreleasedHandlers()).isEmpty();
        assertThat(scenario.app.resourceUsage(Resource.FACTORY_TASKS).current()).isZero();
        claimed.get().dispose();
        claimed.get().dispose();
        assertThat(scenario.disposals).hasValue(1);
    }

    @Test
    void concurrentClaimsTransferTheOwnershipToExactlyOneCaller() throws Exception {
        final Scenario scenario = new Scenario();
        scenario.returnFactoryWhileExecutorRejects();
        awaitTrue(() -> scenario.app.unreleasedHandlers().size() == 1);
        final UnreleasedHandler unreleased = scenario.app.unreleasedHandlers().get(0);
        final int callers = 8;
        final CountDownLatch start = new CountDownLatch(1);
        final AtomicInteger winners = new AtomicInteger();
        final List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            final Thread thread = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                if (unreleased.claim().isPresent()) {
                    winners.incrementAndGet();
                }
            });
            thread.start();
            threads.add(thread);
        }
        start.countDown();
        for (final Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        }

        assertThat(winners).hasValue(1);
        assertThat(scenario.app.resourceUsage(Resource.FACTORY_TASKS).current()).isZero();
    }

    @Test
    void anAcceptedDisposalThatNeverReturnsKeepsTheSlotAndIsNotListedAsUnreleased() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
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
        closeables.add(listener::close);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        assertThat(factoryEntered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
        connection.abort();
        awaitTrue(() -> app.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);

        releaseFactory.countDown();

        assertThat(disposalEntered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
        assertThat(app.resourceUsage(Resource.FACTORY_TASKS).current()).isEqualTo(1);
        assertThat(app.unreleasedHandlers()).isEmpty();
        releaseDisposal.countDown();
        awaitTrue(() -> app.resourceUsage(Resource.FACTORY_TASKS).current() == 0);
    }
}
