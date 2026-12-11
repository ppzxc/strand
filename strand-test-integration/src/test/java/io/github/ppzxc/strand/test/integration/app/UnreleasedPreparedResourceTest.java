package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class UnreleasedPreparedResourceTest {
    private static final Resource[] TRACKED_RESOURCES = {
        Resource.PREPARING_CONNECTIONS,
        Resource.TOTAL_CONNECTIONS,
        Resource.AUTHENTICATION_TASKS,
        Resource.FACTORY_TASKS,
        Resource.RESOLVE_TASKS
    };

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    private static Optional<Throwable> captureFailure(final Runnable action) {
        Optional<Throwable> failure = Optional.empty();
        try {
            action.run();
        } catch (AssertionError error) {
            failure = Optional.of(error);
        }
        return failure;
    }

    private static boolean hasCause(final Optional<Throwable> failure, final Class<? extends Throwable> causeType) {
        return failure.isPresent() && causeType.isInstance(failure.get().getCause());
    }

    private static void observe(final List<String> failures, final boolean matches, final String description) {
        if (!matches) {
            failures.add(description);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void blockedFactoryCanBeClaimedOnceAfterShutdownDeadline(final RigKind kind)
            throws InterruptedException, ExecutionException, TimeoutException {
        final List<String> failures = new ArrayList<>();
        final AppRig serverRig =
                closeables.track(kind.open(new LimitSpec().connections(4).preparing(1)));
        final AppRig clientRig = closeables.track(kind.open(new LimitSpec()));
        final CountDownLatch factoryEntered = new CountDownLatch(1);
        final CountDownLatch releaseFactory = new CountDownLatch(1);
        final AtomicInteger factoryCalls = new AtomicInteger();
        final AtomicInteger disposals = new AtomicInteger();
        final AppTypes.Server server = serverRig.server(new AppRig.ServerSetup()
                .shutdown(Duration.ofMillis(100), Duration.ofMillis(500))
                .factory(connection -> {
                    AppWait.pauseFirstCall(factoryCalls, factoryEntered, releaseFactory);
                    return new AppTypes.Prepared(request -> {}, disposals::incrementAndGet);
                }));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        final AppTypes.Client client = clientRig.client();

        final AppTypes.Connection doomed = AppWait.get(client.connect(listener.address()));
        awaitTrue(() -> factoryEntered.getCount() == 0);
        doomed.abort();
        awaitTrue(() -> server.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        observe(failures, server.usage(Resource.FACTORY_TASKS).current() == 1, "factory task remained active");

        final CompletableFuture<@Nullable Void> stopped = server.shutdown();
        awaitTrue(() -> server.shutdownResult().isDone());
        final ShutdownResult missed = server.shutdownResult().resultNow();
        observe(failures, missed.kind() == ShutdownKind.DEADLINE_EXCEEDED, "shutdown missed its deadline");
        observe(
                failures,
                missed.remainingResources().containsKey(Resource.FACTORY_TASKS),
                "shutdown reported the outstanding factory task");
        observe(failures, !server.resourcesTerminated().isDone(), "resources remained live after the deadline");

        serverRig.rejectAppExecutor();
        releaseFactory.countDown();
        awaitTrue(() -> server.unreleased().size() == 1);
        observe(failures, disposals.get() == 0, "prepared resource was not disposed before claim");
        observe(failures, server.usage(Resource.FACTORY_TASKS).current() == 1, "factory task remained accounted");
        observe(failures, server.unreleased().size() == 1, "one prepared resource awaited claim");
        observe(failures, !server.resourcesTerminated().isDone(), "resources awaited claim");

        final AppTypes.Unreleased unreleased = server.unreleased().get(0);
        final int callers = 8;
        final List<Optional<AppTypes.Prepared>> claims = new PreparedResourceClaimer().claim(unreleased, callers);
        observe(failures, claims.size() == callers, "all concurrent claimers finished");
        final List<AppTypes.Prepared> owned = new ArrayList<>();
        for (final Optional<AppTypes.Prepared> claim : claims) {
            claim.ifPresent(owned::add);
        }
        observe(failures, owned.size() == 1, "exactly one caller claimed the prepared resource");
        observe(failures, server.unreleased().isEmpty(), "claimed resource left the unreleased list");
        observe(failures, server.usage(Resource.FACTORY_TASKS).current() == 0, "factory task accounting cleared");

        observe(failures, disposals.get() == 0, "claim transferred ownership without disposal");
        owned.forEach(AppTypes.Prepared::dispose);
        observe(failures, disposals.get() == 1, "claimed resource was disposed once");

        AppWait.get(server.resourcesTerminated());
        observe(
                failures,
                hasCause(captureFailure(() -> AppWait.get(stopped)), ExecutionException.class),
                "shutdown future reported its deadline failure");
        AppWait.get(listener.closed());
        for (final Resource resource : TRACKED_RESOURCES) {
            observe(failures, server.usage(resource).current() == 0, resource.name() + " usage returned to zero");
        }
        observe(failures, disposals.get() == 1, "prepared resource stayed disposed once");
        assertSoftly(softly -> {
            softly.assertThat(failures)
                    .as("shutdown and claim observations for %s", kind)
                    .isEmpty();
            softly.assertThat(server.shutdownResult().resultNow())
                    .as("shutdown result stayed stable")
                    .isSameAs(missed);
        });
    }
}
