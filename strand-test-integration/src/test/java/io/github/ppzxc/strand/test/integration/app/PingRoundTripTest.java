package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class PingRoundTripTest {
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
    void onlyTheSideWhoseIdlePingWasAnsweredReportsARoundTrip(final RigKind kind) {
        final AppRig rig = closeables.track(kind.open());
        final CompletableFuture<AppTypes.Connection> accepted = new CompletableFuture<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().factory(connection -> {
            accepted.complete(connection);
            return new AppTypes.Prepared(request -> {}, () -> {});
        }));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final AppTypes.Client client = rig.client(
                new AppRig.ClientSetup().liveness(Duration.ofMillis(20), Duration.ofSeconds(AppRig.WAIT_SECONDS)));

        final long startedAt = System.nanoTime();
        final AppTypes.Connection connection = AppWait.get(client.connect(listener.address()));
        closeables.track(connection::abort);
        awaitTrue(() -> connection.lastPingRoundTrip().isPresent());

        final Optional<Duration> pinging = connection.lastPingRoundTrip();
        final Optional<Duration> answering = AppWait.get(accepted).lastPingRoundTrip();
        final Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);
        assertSoftly(softly -> {
            softly.assertThat(pinging)
                    .hasValueSatisfying(time -> assertThat(time).isBetween(Duration.ofNanos(1), elapsed));
            softly.assertThat(answering).isEmpty();
        });
    }
}
