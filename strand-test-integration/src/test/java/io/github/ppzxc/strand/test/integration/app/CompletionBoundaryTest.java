package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class CompletionBoundaryTest {
    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    private static Request request(final String text) {
        return Request.of(TYPE, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void respondOrHold(
            final AppTypes.Inbound inbound, final CountDownLatch handlerEntered, final CountDownLatch releaseHandler)
            throws InterruptedException {
        if (Objects.equals(new String(inbound.payload(), StandardCharsets.UTF_8), "hold")) {
            handlerEntered.countDown();
            releaseHandler.await();
        } else {
            inbound.respond(Status.OK, inbound.payload());
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void listenerConnectionShutdownResultAndResourceTerminationCompleteAtDifferentBoundaries(final RigKind kind)
            throws InterruptedException {
        final AppRig rig = closeables.track(kind.open());
        final CountDownLatch handlerEntered = new CountDownLatch(1);
        final CountDownLatch releaseHandler = new CountDownLatch(1);
        closeables.track(releaseHandler::countDown);
        final List<AppTypes.Inbound> served = new CopyOnWriteArrayList<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup()
                .shutdown(Duration.ofMillis(100), Duration.ofMillis(500))
                .handler(in -> {
                    served.add(in);
                    respondOrHold(in, handlerEntered, releaseHandler);
                }));
        final AppTypes.Client client = rig.client();
        final AppTypes.Listener listener = AppWait.get(server.listen());
        final AppTypes.Connection stuck = AppWait.get(client.connect(listener.address()));
        final AppTypes.Connection alive = AppWait.get(client.connect(listener.address()));
        stuck.request(request("hold"), RequestOptions.noDeadline());
        awaitTrue(() -> handlerEntered.getCount() == 0);

        listener.close();
        AppWait.get(listener.closed());
        final RequestResult echoed = rig.result(
                alive.request(request("still"), RequestOptions.noDeadline()).result());
        final int echoedStatus = echoed.status();
        final long connectionCount = server.usage(Resource.TOTAL_CONNECTIONS).current();

        stuck.abort();
        awaitTrue(() -> stuck.closed().isDone());
        awaitTrue(() -> served.get(0).connection().closed().isDone());
        final long abortedHandlers = server.usage(Resource.HANDLER_TASKS).current();

        final CompletableFuture<@Nullable Void> shutdown = server.shutdown();
        awaitTrue(() -> server.shutdownResult().isDone());
        awaitTrue(shutdown::isDone);
        final boolean shutdownFailed = shutdown.isCompletedExceptionally();
        final ShutdownKind deadlineKind = server.shutdownResult().resultNow().kind();
        final boolean handlerRemains =
                server.shutdownResult().resultNow().remainingResources().getOrDefault(Resource.HANDLER_TASKS, 0L) == 1L;
        final boolean stillRunning = !server.resourcesTerminated().isDone();

        releaseHandler.countDown();
        AppWait.get(server.resourcesTerminated());
        final ShutdownKind finalKind = server.shutdownResult().resultNow().kind();
        awaitTrue(() -> alive.closed().isDone());
        final long finalHandlers = server.usage(Resource.HANDLER_TASKS).current();
        final long finalConnections = server.usage(Resource.TOTAL_CONNECTIONS).current();
        AppWait.get(client.shutdown());
        AppWait.get(client.resourcesTerminated());
        assertSoftly(softly -> {
            softly.assertThat(echoedStatus).isEqualTo(Status.OK);
            softly.assertThat(connectionCount).isEqualTo(2);
            softly.assertThat(abortedHandlers).isEqualTo(1);
            softly.assertThat(shutdownFailed).isTrue();
            softly.assertThat(deadlineKind).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
            softly.assertThat(handlerRemains).isTrue();
            softly.assertThat(stillRunning).isTrue();
            softly.assertThat(finalKind).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
            softly.assertThat(finalHandlers).isZero();
            softly.assertThat(finalConnections).isZero();
        });
    }
}
