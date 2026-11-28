package io.github.ppzxc.strand.integration.app;

import static io.github.ppzxc.strand.integration.app.Rig.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CredentialLifetimeTest {
    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (int i = closeables.size() - 1; i >= 0; i--) {
            closeables.get(i).close();
        }
    }

    static java.util.stream.Stream<RigKind> kinds() {
        return RigKind.all();
    }

    private Rig lastRig;

    private App.Conn connect(final Rig rig, final Rig.ServerSetup setup) throws Exception {
        lastRig = rig;
        closeables.add(rig);
        final App.Server server = rig.server(setup.handler(in -> in.respond(Status.OK, in.payload())));
        final App.Client client = rig.client();
        final App.Lsn listener = Rig.get(server.listen());
        return Rig.get(client.connect(listener.address()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void clientReadsTheLifetimeTheServerAnnounced(final RigKind kind) throws Exception {
        final App.Conn connection = connect(kind.open(), new Rig.ServerSetup().credentialLifetime(300));

        assertThat(connection.credentialLifetime()).hasValue(300);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void clientReadsTheMaximumUnsignedLifetime(final RigKind kind) throws Exception {
        final App.Conn connection = connect(kind.open(), new Rig.ServerSetup().credentialLifetime(0xFFFF_FFFFL));

        assertThat(connection.credentialLifetime()).hasValue(0xFFFF_FFFFL);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void clientSeesNoLifetimeWhenTheServerAnnouncedNone(final RigKind kind) throws Exception {
        final App.Conn connection = connect(kind.open(), new Rig.ServerSetup());

        assertThat(connection.credentialLifetime()).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void libraryDoesNotCloseTheConnectionWhenTheLifetimeIsOver(final RigKind kind) throws Exception {

        final App.Conn connection = connect(kind.open(), new Rig.ServerSetup().credentialLifetime(0));

        assertThat(connection.credentialLifetime()).hasValue(0);
        final RequestResult result = lastRig.result(connection
                .request(Request.of(TYPE, new byte[] {1}), RequestOptions.noDeadline())
                .result());
        assertThat(result.status()).isEqualTo(Status.OK);
        assertThat(connection.closed().isDone()).isFalse();
    }
}
