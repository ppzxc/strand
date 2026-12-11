package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class IdlePingUnresponsiveTest {

    private static final long UNRESPONSIVE = 6;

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
    void anIdleConnectionToAPeerThatStoppedReadingEndsAsUnresponsive(final RigKind kind) throws IOException {
        final AppRig rig = closeables.track(kind.open());
        final List<AppTypes.Inbound> held = new CopyOnWriteArrayList<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().handler(held::add));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final PausableRelay relay = closeables.track(new PausableRelay(listener.address()));
        final AppTypes.Client client =
                rig.client(new AppRig.ClientSetup().liveness(Duration.ofMillis(20), Duration.ofMillis(200)));
        final AppTypes.Connection connection = AppWait.get(client.connect(relay.address()));
        closeables.track(connection::abort);
        final RequestHandle pending = connection.request(
                Request.of(TYPE, "idle".getBytes(StandardCharsets.UTF_8)), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 1);

        relay.pauseClientToServer();

        awaitTrue(() -> connection.closed().isDone());
        final CloseNotice notice = rig.result(connection.closed());
        final RequestResult result = rig.result(pending.result());
        assertSoftly(softly -> {
            softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
            softly.assertThat(notice.errorCode()).isEqualTo(UNRESPONSIVE);
            softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        });
    }
}
