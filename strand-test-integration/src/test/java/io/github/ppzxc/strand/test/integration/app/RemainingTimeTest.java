package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class RemainingTimeTest {
    private static final Duration TIMEOUT = Duration.ofMinutes(1);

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
    void theRemainingTimeFallsWhileTheRequestWaitsBehindAnEarlierHandler(final RigKind kind)
            throws InterruptedException {
        final AppRig rig = closeables.track(kind.open());
        final CountDownLatch release = new CountDownLatch(1);
        final List<Optional<Duration>> remaining = new CopyOnWriteArrayList<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().handler(request -> {
            remaining.add(request.remainingTime());
            release.await();
        }));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final AppTypes.Connection connection = AppWait.get(rig.client().connect(listener.address()));
        closeables.track(connection::abort);
        closeables.track(release::countDown);

        connection.request(Request.of(TYPE, new byte[0]), RequestOptions.noDeadline());
        final long sentAt = System.nanoTime();
        connection.request(
                Request.of(TYPE, new byte[0])
                        .extensions(Extensions.builder()
                                .timeoutMillis(TIMEOUT.toMillis())
                                .build()),
                RequestOptions.noDeadline());
        awaitTrue(() -> server.usage(Resource.INCOMING_REQUESTS).current() == 2 && !remaining.isEmpty());
        final long receivedBy = System.nanoTime();
        Thread.sleep(200);
        final Duration waited = Duration.ofNanos(System.nanoTime() - receivedBy);
        final int startedHandlers = remaining.size();
        release.countDown();
        awaitTrue(() -> remaining.size() == 2);
        final Duration sinceSent = Duration.ofNanos(System.nanoTime() - sentAt);

        assertSoftly(softly -> {
            softly.assertThat(startedHandlers).isEqualTo(1);
            softly.assertThat(remaining.get(0)).isEmpty();
            softly.assertThat(remaining.get(1))
                    .hasValueSatisfying(
                            left -> assertThat(left).isBetween(TIMEOUT.minus(sinceSent), TIMEOUT.minus(waited)));
        });
    }
}
