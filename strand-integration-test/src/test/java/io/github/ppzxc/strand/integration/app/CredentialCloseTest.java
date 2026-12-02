package io.github.ppzxc.strand.integration.app;

import static io.github.ppzxc.strand.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.integration.app.AppRig.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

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

    private static final class ConnectionPair {
        final AppRig rig;
        final AppTypes.Connection client;
        final AppTypes.Connection server;
        final List<AppTypes.Inbound> served = new CopyOnWriteArrayList<>();

        ConnectionPair(final TrackedResources closeables, final RigKind kind) {
            rig = kind.open();
            closeables.track(rig);
            final AtomicReference<AppTypes.Connection> accepted = new AtomicReference<>();
            final AppTypes.Server serverEndpoint = rig.server(new AppRig.ServerSetup().factory(connection -> {
                accepted.set(connection);
                return new AppTypes.Prepared(served::add, () -> {});
            }));
            final AppTypes.Listener listener = AppRig.get(serverEndpoint.listen());
            closeables.track(listener::close);
            client = AppRig.get(rig.client().connect(listener.address()));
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

        void onClient(final Consumer<AppTypes.Connection> action) {
            action.accept(client);
        }

        void onServer(final Consumer<AppTypes.Connection> action) {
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

    private CloseNotice expectErrorClose(
            final RigKind kind, final Consumer<AppTypes.Connection> action, final long errorCode) {
        final ConnectionPair pair = new ConnectionPair(closeables, kind);
        pair.onServer(action);
        final CloseNotice peer = pair.clientNotice();
        assertThat(peer.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        assertThat(peer.sender()).contains(CloseNotice.Sender.PEER);
        final CloseNotice local = pair.serverNotice();
        assertThat(local.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        assertThat(local.errorCode()).isEqualTo(errorCode);
        assertThat(local.sender()).contains(CloseNotice.Sender.LOCAL);
        return peer;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void expiredCredentialClosesWithNoErrorSeenAsPeerClose(final RigKind kind) {
        final ConnectionPair pair = new ConnectionPair(closeables, kind);
        pair.onServer(AppTypes.Connection::expireCredential);
        final CloseNotice peer = pair.clientNotice();
        final CloseNotice local = pair.serverNotice();
        assertSoftly(softly -> {
            softly.assertThat(peer.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
            softly.assertThat(peer.sender()).contains(CloseNotice.Sender.PEER);
            softly.assertThat(local.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
            softly.assertThat(local.sender()).contains(CloseNotice.Sender.LOCAL);
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void revokedCredentialClosesWithUnauthenticated(final RigKind kind) {
        assertThat(expectErrorClose(kind, AppTypes.Connection::revokeCredential, UNAUTHENTICATED)
                        .errorCode())
                .isEqualTo(UNAUTHENTICATED);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void excessiveUseClosesWithExcessiveUse(final RigKind kind) {
        assertThat(expectErrorClose(kind, AppTypes.Connection::closeExcessiveUse, EXCESSIVE_USE)
                        .errorCode())
                .isEqualTo(EXCESSIVE_USE);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void expiryClosesOnlyAfterPendingStreamsEnd(final RigKind kind) {
        final ConnectionPair pair = new ConnectionPair(closeables, kind);
        pair.sendPending();
        pair.onServer(AppTypes.Connection::expireCredential);

        final boolean clientWasOpen = !pair.clientClosed();
        final boolean serverWasOpen = !pair.serverClosed();
        pair.respond(0, new byte[0]);
        final CloseNotice.Kind kindAfterResponse = pair.clientNotice().kind();
        assertSoftly(softly -> {
            softly.assertThat(clientWasOpen).isTrue();
            softly.assertThat(serverWasOpen).isTrue();
            softly.assertThat(kindAfterResponse).isEqualTo(CloseNotice.Kind.CLOSE);
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void revocationClosesAtOnceEvenWithPendingStream(final RigKind kind) {
        final ConnectionPair pair = new ConnectionPair(closeables, kind);
        pair.sendPending();
        pair.onServer(AppTypes.Connection::revokeCredential);
        assertThat(pair.clientNotice().errorCode()).isEqualTo(UNAUTHENTICATED);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void excessiveUseClosesAtOnceEvenWithPendingStream(final RigKind kind) {
        final ConnectionPair pair = new ConnectionPair(closeables, kind);
        pair.sendPending();
        pair.onServer(AppTypes.Connection::closeExcessiveUse);
        assertThat(pair.clientNotice().errorCode()).isEqualTo(EXCESSIVE_USE);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void actionsAfterTheConnectionEndedDoNothing(final RigKind kind) {
        final ConnectionPair pair = new ConnectionPair(closeables, kind);
        pair.onServer(AppTypes.Connection::revokeCredential);
        pair.clientNotice();
        pair.serverNotice();
        pair.onServer(AppTypes.Connection::expireCredential);
        pair.onServer(AppTypes.Connection::revokeCredential);
        pair.onServer(AppTypes.Connection::closeExcessiveUse);
        final long serverError = pair.serverNotice().errorCode();
        final long clientError = pair.clientNotice().errorCode();
        assertSoftly(softly -> {
            softly.assertThat(serverError).isEqualTo(UNAUTHENTICATED);
            softly.assertThat(clientError).isEqualTo(UNAUTHENTICATED);
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void actionsAfterSendingCloseKeepTheFirstReason(final RigKind kind) {
        final ConnectionPair pair = new ConnectionPair(closeables, kind);
        pair.onServer(AppTypes.Connection::close);
        pair.onServer(AppTypes.Connection::revokeCredential);
        pair.onServer(AppTypes.Connection::closeExcessiveUse);
        final CloseNotice.Kind clientKind = pair.clientNotice().kind();
        final CloseNotice.Kind serverKind = pair.serverNotice().kind();
        assertSoftly(softly -> {
            softly.assertThat(clientKind).isEqualTo(CloseNotice.Kind.CLOSE);
            softly.assertThat(serverKind).isEqualTo(CloseNotice.Kind.CLOSE);
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void actionsAfterReceivingCloseDoNothing(final RigKind kind) {
        final ConnectionPair pair = new ConnectionPair(closeables, kind);
        pair.onClient(AppTypes.Connection::close);
        final CloseNotice.Kind serverKind = pair.serverNotice().kind();
        pair.onServer(AppTypes.Connection::revokeCredential);
        pair.onServer(AppTypes.Connection::closeExcessiveUse);
        final CloseNotice.Kind clientKind = pair.clientNotice().kind();
        assertSoftly(softly -> {
            softly.assertThat(serverKind).isEqualTo(CloseNotice.Kind.CLOSE);
            softly.assertThat(clientKind).isEqualTo(CloseNotice.Kind.CLOSE);
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void clientConnectionRejectsExpiryAndRevocation(final RigKind kind) {
        final ConnectionPair pair = new ConnectionPair(closeables, kind);
        assertSoftly(softly -> {
            softly.assertThatThrownBy(() -> pair.onClient(AppTypes.Connection::expireCredential))
                    .isInstanceOf(IllegalStateException.class);
            softly.assertThatThrownBy(() -> pair.onClient(AppTypes.Connection::revokeCredential))
                    .isInstanceOf(IllegalStateException.class);
            pair.onClient(AppTypes.Connection::closeExcessiveUse);
            softly.assertThat(pair.serverNotice().errorCode()).isEqualTo(EXCESSIVE_USE);
        });
    }
}
