package io.github.ppzxc.strand.integration.app;

import static io.github.ppzxc.strand.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class ResourceReleaseTest {
    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    private static void spinUntilDone(final Result<?> result) {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppRig.WAIT_SECONDS);
        while (!result.isDone()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("완료하지 않았다");
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void socketsAreAlreadyReleasedWhenConnectionClosedIsObservedOnBothSides(final RigKind kind) throws IOException {
        assumeTrue(ResourceProbe.socketsVisible(), "/proc/self/fd가 없는 플랫폼");
        final AppRig rig = closeables.track(kind.open());
        final List<AppTypes.Inbound> served = new CopyOnWriteArrayList<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().handler(request -> {
            served.add(request);
            request.respond(Status.OK, request.payload());
        }));
        final AppTypes.Client client = rig.client();
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);

        final Set<String> baseline = ResourceProbe.sockets();

        for (int i = 0; i < 10; i++) {
            final int attempt = i;
            final AppTypes.Connection connection = AppWait.get(client.connect(listener.address()));
            final RequestResult echoed = rig.result(connection
                    .request(Request.of(TYPE, "ping".getBytes(StandardCharsets.UTF_8)), RequestOptions.noDeadline())
                    .result());
            final int status = echoed.status();
            final AppTypes.Connection accepted = served.get(served.size() - 1).connection();

            if (i % 2 == 0) {
                connection.close();
            } else {
                connection.abort();
            }
            spinUntilDone(connection.closed());
            spinUntilDone(accepted.closed());

            final Set<String> remainingSockets = ResourceProbe.socketsSince(baseline);
            assertSoftly(softly -> {
                softly.assertThat(status).isEqualTo(Status.OK);
                softly.assertThat(remainingSockets)
                        .as("closed()를 관찰한 직후 남은 소켓(%d번째)", attempt)
                        .isEmpty();
            });
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void nothingTheTestStartedRemainsAfterTheOwnersReportTheirResourcesTerminated(final RigKind kind)
            throws IOException {
        final Set<Thread> threadsBefore = ResourceProbe.strandThreads();
        final Set<String> socketsBefore = ResourceProbe.socketsVisible() ? ResourceProbe.sockets() : null;
        final AppRig rig = closeables.track(kind.open());
        final List<AppTypes.Inbound> held = new CopyOnWriteArrayList<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup()
                .shutdown(Duration.ofMillis(100), Duration.ofSeconds(5))
                .handler(held::add));
        final AppTypes.Client client = rig.client();
        final AppTypes.Listener listener = AppWait.get(server.listen());
        final AppTypes.Connection closedEarly = AppWait.get(client.connect(listener.address()));
        closedEarly.close();
        awaitTrue(() -> closedEarly.closed().isDone());

        final AppTypes.Connection busy = AppWait.get(client.connect(listener.address()));
        final RequestHandle pending =
                busy.request(Request.of(TYPE, "hold".getBytes(StandardCharsets.UTF_8)), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 1);

        listener.close();
        AppWait.get(listener.closed());
        AppWait.get(client.shutdown());
        AppWait.get(server.shutdown());
        AppWait.get(client.resourcesTerminated());
        AppWait.get(server.resourcesTerminated());

        final boolean pendingDone = pending.result().isDone();
        final ShutdownKind clientKind = client.shutdownResult().resultNow().kind();
        final ShutdownKind serverKind = server.shutdownResult().resultNow().kind();
        final boolean socketsClear = socketsBefore == null
                || ResourceProbe.socketsSince(socketsBefore).isEmpty();
        assertSoftly(softly -> {
            softly.assertThat(pendingDone).isTrue();
            if (pendingDone) {
                softly.assertThat(pending.result().resultNow().certainty()).isNotEqualTo(Certainty.RESPONSE);
            }
            softly.assertThat(clientKind).isEqualTo(ShutdownKind.COMPLETED);
            softly.assertThat(serverKind).isEqualTo(ShutdownKind.COMPLETED);
            softly.assertThat(socketsClear).as("남은 소켓").isTrue();
        });

        awaitTrue(() -> {
            final Set<Thread> remaining = ResourceProbe.strandThreads();
            remaining.removeAll(threadsBefore);
            return remaining.isEmpty();
        });
        if (kind.isNetty()) {
            awaitTrue(() -> {
                try {
                    return !ResourceProbe.hasScheduledTasks(((NettyRig) rig).group);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("scheduled task check was interrupted", interrupted);
                } catch (ReflectiveOperationException | ExecutionException | TimeoutException failure) {
                    throw new AssertionError("scheduled task check failed", failure);
                }
            });
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void tlsPlaintextAndCiphertextSpacesAreCountedSeparatelyAndReturnedAfterTheRealCleanup(final RigKind kind) {
        final AppRig rig = closeables.track(kind.open());
        final List<AppTypes.Inbound> served = new CopyOnWriteArrayList<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().handler(served::add));
        final AppTypes.Client client = rig.client();
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final AppTypes.Connection connection = AppWait.get(client.connect(listener.address()));
        connection.request(Request.of(TYPE, new byte[1]), RequestOptions.noDeadline());
        awaitTrue(() -> served.size() == 1);

        final long plaintext = client.usage(Resource.TLS_PLAINTEXT_BYTES).current();
        final long ciphertext = client.usage(Resource.TLS_CIPHERTEXT_BYTES).current();
        final long control = client.usage(Resource.TLS_CONTROL_BYTES).current();
        assertSoftly(softly -> {
            if (kind.isTls()) {
                softly.assertThat(plaintext).isPositive();
                softly.assertThat(ciphertext).isPositive();
                softly.assertThat(ciphertext).isNotEqualTo(plaintext);
                softly.assertThat(control).isPositive();
            } else {
                softly.assertThat(plaintext + ciphertext + control).isZero();
            }
        });

        connection.abort();
        awaitTrue(() -> connection.closed().isDone());
        awaitTrue(() -> served.get(0).connection().closed().isDone());

        for (final Resource resource :
                new Resource[] {Resource.TLS_PLAINTEXT_BYTES, Resource.TLS_CIPHERTEXT_BYTES, Resource.TLS_CONTROL_BYTES
                }) {
            awaitTrue(() -> client.usage(resource).current() == 0);
            awaitTrue(() -> server.usage(resource).current() == 0);
        }
    }
}
