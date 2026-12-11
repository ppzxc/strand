package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class CredentialLifetimeTest {
    private AppRig lastRig;

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    private AppTypes.Connection connect(final AppRig rig, final AppRig.ServerSetup setup) {
        lastRig = rig;
        closeables.track(rig);
        final AppTypes.Server server = rig.server(setup.handler(in -> in.respond(Status.OK, in.payload())));
        final AppTypes.Client client = rig.client();
        final AppTypes.Listener listener = AppWait.get(server.listen());
        return AppWait.get(client.connect(listener.address()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void clientReadsTheLifetimeTheServerAnnounced(final RigKind kind) {
        final AppTypes.Connection connection = connect(kind.open(), new AppRig.ServerSetup().credentialLifetime(300));

        assertThat(connection.credentialLifetime()).hasValue(300);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void clientReadsTheMaximumUnsignedLifetime(final RigKind kind) {
        final AppTypes.Connection connection =
                connect(kind.open(), new AppRig.ServerSetup().credentialLifetime(0xFFFF_FFFFL));

        assertThat(connection.credentialLifetime()).hasValue(0xFFFF_FFFFL);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void clientSeesNoLifetimeWhenTheServerAnnouncedNone(final RigKind kind) {
        final AppTypes.Connection connection = connect(kind.open(), new AppRig.ServerSetup());

        assertThat(connection.credentialLifetime()).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void libraryDoesNotCloseTheConnectionWhenTheLifetimeIsOver(final RigKind kind) {

        final AppTypes.Connection connection = connect(kind.open(), new AppRig.ServerSetup().credentialLifetime(0));
        assertSoftly(softly -> {
            softly.assertThat(connection.credentialLifetime()).hasValue(0);
            final RequestResult result = lastRig.result(connection
                    .request(Request.of(TYPE, new byte[] {1}), RequestOptions.noDeadline())
                    .result());
            softly.assertThat(result.status()).isEqualTo(Status.OK);
            softly.assertThat(connection.closed().isDone()).isFalse();
        });
    }
}
