package io.github.ppzxc.strand.integration.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class CredentialCloseTest {
    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    private CloseNotice expectErrorClose(
            final RigKind kind, final Consumer<AppTypes.Connection> action, final long errorCode) {
        final CredentialPair pair = new CredentialPair(closeables, kind);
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
        final CredentialPair pair = new CredentialPair(closeables, kind);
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
        assertThat(expectErrorClose(kind, AppTypes.Connection::revokeCredential, CredentialPair.UNAUTHENTICATED)
                        .errorCode())
                .isEqualTo(CredentialPair.UNAUTHENTICATED);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void excessiveUseClosesWithExcessiveUse(final RigKind kind) {
        assertThat(expectErrorClose(kind, AppTypes.Connection::closeExcessiveUse, CredentialPair.EXCESSIVE_USE)
                        .errorCode())
                .isEqualTo(CredentialPair.EXCESSIVE_USE);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void expiryClosesOnlyAfterPendingStreamsEnd(final RigKind kind) {
        final CredentialPair pair = new CredentialPair(closeables, kind);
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
        final CredentialPair pair = new CredentialPair(closeables, kind);
        pair.sendPending();
        pair.onServer(AppTypes.Connection::revokeCredential);
        assertThat(pair.clientNotice().errorCode()).isEqualTo(CredentialPair.UNAUTHENTICATED);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void excessiveUseClosesAtOnceEvenWithPendingStream(final RigKind kind) {
        final CredentialPair pair = new CredentialPair(closeables, kind);
        pair.sendPending();
        pair.onServer(AppTypes.Connection::closeExcessiveUse);
        assertThat(pair.clientNotice().errorCode()).isEqualTo(CredentialPair.EXCESSIVE_USE);
    }
}
