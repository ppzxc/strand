package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ShutdownHandlerRaceTest {
    private static final int RACE_ROUNDS = 40;
    private static final long DELAY_STEP_NANOS = 20_000;
    private static final int LATE_ROUNDS = 3;
    private static final Duration NEVER = Duration.ofMinutes(5);

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void shutdownFinishesWhenItRacesTheLastHandlerReturn(final RigKind kind) {
        final AppRig rig = closeables.track(kind.open());
        for (int round = 0; round < RACE_ROUNDS; round++) {
            assertThat(raceShutdownWithTheLastReturn(rig, round * DELAY_STEP_NANOS)
                            .kind())
                    .isEqualTo(ShutdownKind.COMPLETED);
        }
    }

    private ShutdownResult raceShutdownWithTheLastReturn(final AppRig rig, final long returnDelayNanos) {
        final CountDownLatch start = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AppTypes.Server server = serverWithOnlyAHandlerLeft(rig, release, NEVER, NEVER.plus(NEVER));
        final CompletableFuture<@Nullable Void> stopping = CompletableFuture.runAsync(
                () -> {
                    AppWait.awaitStart(start);
                    AppWait.get(server.shutdown());
                },
                rig.pool);

        start.countDown();
        LockSupport.parkNanos(returnDelayNanos);
        release.countDown();

        AppWait.get(stopping);
        AppWait.get(server.resourcesTerminated());
        return server.shutdownResult().resultNow();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void handlerReturnAfterTheMissedDeadlineTerminatesTheResources(final RigKind kind) {
        final AppRig rig = closeables.track(kind.open());
        for (int round = 0; round < LATE_ROUNDS; round++) {
            final ShutdownResult missed = returnAfterTheMissedDeadline(rig);
            assertThat(missed.kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
            assertThat(missed.remainingResources()).containsOnlyKeys(Resource.HANDLER_TASKS);
        }
    }

    private ShutdownResult returnAfterTheMissedDeadline(final AppRig rig) {
        final CountDownLatch release = new CountDownLatch(1);
        final AppTypes.Server server =
                serverWithOnlyAHandlerLeft(rig, release, Duration.ofMillis(20), Duration.ofMillis(100));

        final CompletableFuture<@Nullable Void> stopped = server.shutdown();
        awaitTrue(stopped::isDone);
        final ShutdownResult missed = server.shutdownResult().resultNow();
        final boolean liveBeforeReturn = !server.resourcesTerminated().isDone();
        release.countDown();
        AppWait.get(server.resourcesTerminated());

        assertSoftly(softly -> {
            softly.assertThat(liveBeforeReturn).isTrue();
            softly.assertThat(stopped).isCompletedExceptionally();
            softly.assertThat(server.shutdownResult().resultNow()).isSameAs(missed);
        });
        return missed;
    }

    private AppTypes.Server serverWithOnlyAHandlerLeft(
            final AppRig rig, final CountDownLatch release, final Duration grace, final Duration deadline) {
        final CountDownLatch handling = new CountDownLatch(1);
        final CompletableFuture<AppTypes.Connection> accepted = new CompletableFuture<>();
        final AppTypes.Server server =
                rig.server(new AppRig.ServerSetup().shutdown(grace, deadline).handler(request -> {
                    accepted.complete(request.connection());
                    handling.countDown();
                    release.await();
                }));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final AppTypes.Connection connection = AppWait.get(rig.client().connect(listener.address()));
        closeables.track(connection::abort);
        connection.request(Request.of(TYPE, new byte[] {1}), RequestOptions.noDeadline());
        AppWait.awaitStart(handling);

        listener.close();
        AppWait.get(listener.closed());
        AppWait.get(accepted).abort();
        awaitTrue(() -> server.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        assertThat(server.usage(Resource.HANDLER_TASKS).current()).isEqualTo(1);
        return server;
    }
}
