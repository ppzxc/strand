package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class ReservedStatusTest {
    private final TrackedResources closeables = new TrackedResources();

    private static byte[] emptyBody() {
        return new byte[0];
    }

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void respondRejectsReservedStatusImmediatelyAndKeepsTheRequestAnswerable(final RigKind kind) {
        final AppRig rig = closeables.track(kind.open());
        final List<AppTypes.Inbound> served = new CopyOnWriteArrayList<>();
        final AtomicReference<AppTypes.Connection> accepted = new AtomicReference<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().factory(connection -> {
            accepted.set(connection);
            return new AppTypes.Prepared(served::add, () -> {});
        }));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final AppTypes.Connection client = AppWait.get(rig.client().connect(listener.address()));
        closeables.track(client::abort);
        awaitTrue(() -> accepted.get() != null);
        client.request(Request.of(TYPE, new byte[] {1}), RequestOptions.noDeadline());
        awaitTrue(() -> served.size() == 1);
        final AppTypes.Inbound request = served.get(0);

        assertSoftly(softly -> {
            for (final int status : new int[] {17, 255, 256, -1}) {
                softly.assertThatThrownBy(() -> request.respond(status, emptyBody()))
                        .isInstanceOf(IllegalArgumentException.class);
            }

            final ResponseAcceptance acceptance = rig.result(request.respond(16, new byte[0]));
            softly.assertThat(acceptance.kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        });
    }
}
