package io.github.ppzxc.strand.integration.app;

import static io.github.ppzxc.strand.integration.app.Rig.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class PreparationOverlapTest {
    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    private static Throwable rootCause(final Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void preparationSaturationCancelLateFactoryRejectedDisposalClaimAndMissedShutdownDeadlineOverlap(final RigKind kind)
            throws InterruptedException {
        final Rig serverRig =
                closeables.track(kind.open(new Spec().connections(4).preparing(1)));
        final Rig clientRig = closeables.track(kind.open(new Spec()));
        final CountDownLatch authEntered = new CountDownLatch(1);
        final CountDownLatch releaseAuth = new CountDownLatch(1);
        final CountDownLatch factoryEntered = new CountDownLatch(1);
        final CountDownLatch releaseFactory = new CountDownLatch(1);
        final AtomicInteger authCalls = new AtomicInteger();
        final AtomicInteger factoryCalls = new AtomicInteger();
        final AtomicInteger disposals = new AtomicInteger();
        final App.Server server = serverRig.server(new Rig.ServerSetup()
                .shutdown(Duration.ofMillis(100), Duration.ofMillis(500))
                .auth(mechanism -> {
                    if (authCalls.getAndIncrement() == 0) {
                        authEntered.countDown();
                        releaseAuth.await();
                    }
                    return "peer";
                })
                .factory(connection -> {
                    if (factoryCalls.getAndIncrement() == 0) {
                        factoryEntered.countDown();
                        releaseFactory.await();
                    }
                    return new App.Prepared(request -> {}, disposals::incrementAndGet);
                }));
        final App.Lsn listener = Rig.get(server.listen());
        final App.Client client = clientRig.client();

        final App.Attempt held = client.connectAttempt(listener.address());
        final CompletableFuture<App.Conn> heldResult = held.result();
        assertThat(authEntered.await(Rig.WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        final App.Attempt refused = client.connectAttempt(listener.address());
        assertThatThrownBy(() -> Rig.get(refused.result()))
                .isInstanceOf(AssertionError.class)
                .hasCauseInstanceOf(ExecutionException.class);
        assertThat(server.usage(Resource.PREPARING_CONNECTIONS).rejections()).isEqualTo(1);
        assertThat(authCalls).hasValue(1);

        assertThat(held.cancel()).isTrue();
        assertThatThrownBy(() -> Rig.get(heldResult))
                .isInstanceOf(AssertionError.class)
                .hasCauseInstanceOf(ExecutionException.class)
                .satisfies(error -> assertThat(rootCause(error).getClass().getSimpleName())
                        .isEqualTo("ConnectionAttemptCancelledException"));
        Rig.get(held.transportReleased());
        awaitTrue(() -> server.usage(Resource.PREPARING_CONNECTIONS).current() == 0);
        assertThat(server.usage(Resource.AUTHENTICATION_TASKS).current()).isEqualTo(1);

        releaseAuth.countDown();
        awaitTrue(() -> server.usage(Resource.AUTHENTICATION_TASKS).current() == 0);
        awaitTrue(() -> server.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        assertThat(factoryCalls).hasValue(0);
        assertThat(heldResult.isCompletedExceptionally()).isTrue();

        final App.Conn doomed = Rig.get(client.connect(listener.address()));
        assertThat(factoryEntered.await(Rig.WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        doomed.abort();
        awaitTrue(() -> server.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        assertThat(server.usage(Resource.FACTORY_TASKS).current()).isEqualTo(1);

        final CompletableFuture<@Nullable Void> stopped = server.shutdown();
        awaitTrue(() -> server.shutdownResult().isDone());
        final ShutdownResult missed = server.shutdownResult().resultNow();
        assertThat(missed.kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
        assertThat(missed.remainingResources()).containsKey(Resource.FACTORY_TASKS);
        assertThat(server.resourcesTerminated().isDone()).isFalse();

        serverRig.rejectAppExecutor();
        releaseFactory.countDown();
        awaitTrue(() -> server.unreleased().size() == 1);
        assertThat(disposals).hasValue(0);
        assertThat(server.usage(Resource.FACTORY_TASKS).current()).isEqualTo(1);
        assertThat(server.unreleased()).hasSize(1);
        assertThat(server.resourcesTerminated().isDone()).isFalse();

        final App.Unreleased unreleased = server.unreleased().get(0);
        final int callers = 8;
        final CountDownLatch start = new CountDownLatch(1);
        final List<Optional<App.Prepared>> claims = new CopyOnWriteArrayList<>();
        final List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            final Thread thread = new Thread(() -> {
                try {
                    start.await();
                    claims.add(unreleased.claim());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            thread.start();
            threads.add(thread);
        }
        start.countDown();
        for (final Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(Rig.WAIT_SECONDS));
        }
        assertThat(claims).hasSize(callers);
        final List<App.Prepared> owned = new ArrayList<>();
        for (final Optional<App.Prepared> claim : claims) {
            claim.ifPresent(owned::add);
        }
        assertThat(owned).hasSize(1);
        assertThat(server.unreleased()).isEmpty();
        assertThat(server.usage(Resource.FACTORY_TASKS).current()).isZero();

        assertThat(disposals).hasValue(0);
        owned.forEach(App.Prepared::dispose);
        assertThat(disposals).hasValue(1);

        Rig.get(server.resourcesTerminated());
        assertThat(server.shutdownResult().resultNow()).isSameAs(missed);
        assertThatThrownBy(() -> Rig.get(stopped))
                .isInstanceOf(AssertionError.class)
                .hasCauseInstanceOf(ExecutionException.class);
        Rig.get(listener.closed());
        for (final Resource resource : new Resource[] {
            Resource.PREPARING_CONNECTIONS,
            Resource.TOTAL_CONNECTIONS,
            Resource.AUTHENTICATION_TASKS,
            Resource.FACTORY_TASKS,
            Resource.RESOLVE_TASKS
        }) {
            assertThat(server.usage(resource).current()).as(resource.name()).isZero();
        }
        assertThat(disposals).hasValue(1);
    }
}
