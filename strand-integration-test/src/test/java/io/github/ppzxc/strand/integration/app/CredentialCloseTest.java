package io.github.ppzxc.strand.integration.app;

import static io.github.ppzxc.strand.integration.app.Rig.TYPE;
import static io.github.ppzxc.strand.integration.app.Rig.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class CredentialCloseTest {
    private static final long EXCESSIVE_USE = 5;
    private static final long UNAUTHENTICATED = 7;

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    private static final class Pair {
        final Rig rig;
        final App.Conn client;
        final App.Conn server;
        final List<App.In> served = new CopyOnWriteArrayList<>();

        Pair(final TrackedResources closeables, final RigKind kind) {
            rig = kind.open();
            closeables.track(rig);
            final AtomicReference<App.Conn> accepted = new AtomicReference<>();
            final App.Server serverEndpoint = rig.server(new Rig.ServerSetup().factory(connection -> {
                accepted.set(connection);
                return new App.Prepared(served::add, () -> {});
            }));
            final App.Lsn listener = Rig.get(serverEndpoint.listen());
            closeables.track(listener::close);
            client = Rig.get(rig.client().connect(listener.address()));
            closeables.track(client::abort);
            awaitTrue(() -> accepted.get() != null);
            server = accepted.get();
        }

        CloseNotice clientNotice() {
            return rig.result(client.closed());
        }

        CloseNotice serverNotice() {
            return rig.result(server.closed());
        }

        boolean clientClosed() {
            return client.closed().isDone();
        }

        boolean serverClosed() {
            return server.closed().isDone();
        }

        void onClient(final Consumer<App.Conn> action) {
            action.accept(client);
        }

        void onServer(final Consumer<App.Conn> action) {
            action.accept(server);
        }

        void respond(final int status, final byte[] body) {
            served.get(0).respond(status, body);
        }

        void sendPending() {

            while (served.isEmpty()) {
                final RequestHandle handle = client.request(
                        Request.of(TYPE, "p".getBytes(StandardCharsets.UTF_8)), RequestOptions.noDeadline());
                awaitTrue(() -> !served.isEmpty() || handle.result().isDone());
            }
            assertThat(served).hasSize(1);
        }
    }

    private void expectErrorClose(final RigKind kind, final Consumer<App.Conn> action, final long errorCode) {
        final Pair pair = new Pair(closeables, kind);
        pair.onServer(action);
        final CloseNotice peer = pair.clientNotice();
        assertThat(peer.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        assertThat(peer.errorCode()).isEqualTo(errorCode);
        assertThat(peer.sender()).contains(CloseNotice.Sender.PEER);
        final CloseNotice local = pair.serverNotice();
        assertThat(local.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        assertThat(local.errorCode()).isEqualTo(errorCode);
        assertThat(local.sender()).contains(CloseNotice.Sender.LOCAL);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void expiredCredentialClosesWithNoErrorSeenAsPeerClose(final RigKind kind) {
        final Pair pair = new Pair(closeables, kind);
        pair.onServer(App.Conn::expireCredential);
        final CloseNotice peer = pair.clientNotice();
        assertThat(peer.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(peer.sender()).contains(CloseNotice.Sender.PEER);
        final CloseNotice local = pair.serverNotice();
        assertThat(local.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(local.sender()).contains(CloseNotice.Sender.LOCAL);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void revokedCredentialClosesWithUnauthenticated(final RigKind kind) {
        expectErrorClose(kind, App.Conn::revokeCredential, UNAUTHENTICATED);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void excessiveUseClosesWithExcessiveUse(final RigKind kind) {
        expectErrorClose(kind, App.Conn::closeExcessiveUse, EXCESSIVE_USE);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void expiryClosesOnlyAfterPendingStreamsEnd(final RigKind kind) {
        final Pair pair = new Pair(closeables, kind);
        pair.sendPending();
        pair.onServer(App.Conn::expireCredential);

        assertThat(pair.clientClosed()).isFalse();
        assertThat(pair.serverClosed()).isFalse();
        pair.respond(0, new byte[0]);
        assertThat(pair.clientNotice().kind()).isEqualTo(CloseNotice.Kind.CLOSE);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void revocationClosesAtOnceEvenWithPendingStream(final RigKind kind) {
        final Pair pair = new Pair(closeables, kind);
        pair.sendPending();
        pair.onServer(App.Conn::revokeCredential);
        assertThat(pair.clientNotice().errorCode()).isEqualTo(UNAUTHENTICATED);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void excessiveUseClosesAtOnceEvenWithPendingStream(final RigKind kind) {
        final Pair pair = new Pair(closeables, kind);
        pair.sendPending();
        pair.onServer(App.Conn::closeExcessiveUse);
        assertThat(pair.clientNotice().errorCode()).isEqualTo(EXCESSIVE_USE);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void actionsAfterTheConnectionEndedDoNothing(final RigKind kind) {
        final Pair pair = new Pair(closeables, kind);
        pair.onServer(App.Conn::revokeCredential);
        pair.clientNotice();
        pair.serverNotice();
        pair.onServer(App.Conn::expireCredential);
        pair.onServer(App.Conn::revokeCredential);
        pair.onServer(App.Conn::closeExcessiveUse);
        assertThat(pair.serverNotice().errorCode()).isEqualTo(UNAUTHENTICATED);
        assertThat(pair.clientNotice().errorCode()).isEqualTo(UNAUTHENTICATED);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void actionsAfterSendingCloseKeepTheFirstReason(final RigKind kind) {
        final Pair pair = new Pair(closeables, kind);
        pair.onServer(App.Conn::close);
        pair.onServer(App.Conn::revokeCredential);
        pair.onServer(App.Conn::closeExcessiveUse);
        assertThat(pair.clientNotice().kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(pair.serverNotice().kind()).isEqualTo(CloseNotice.Kind.CLOSE);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void actionsAfterReceivingCloseDoNothing(final RigKind kind) {
        final Pair pair = new Pair(closeables, kind);
        pair.onClient(App.Conn::close);
        assertThat(pair.serverNotice().kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        pair.onServer(App.Conn::revokeCredential);
        pair.onServer(App.Conn::closeExcessiveUse);
        assertThat(pair.clientNotice().kind()).isEqualTo(CloseNotice.Kind.CLOSE);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void clientConnectionRejectsExpiryAndRevocation(final RigKind kind) {
        final Pair pair = new Pair(closeables, kind);
        assertThatThrownBy(() -> pair.onClient(App.Conn::expireCredential)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> pair.onClient(App.Conn::revokeCredential)).isInstanceOf(IllegalStateException.class);

        pair.onClient(App.Conn::closeExcessiveUse);
        assertThat(pair.serverNotice().errorCode()).isEqualTo(EXCESSIVE_USE);
    }
}
