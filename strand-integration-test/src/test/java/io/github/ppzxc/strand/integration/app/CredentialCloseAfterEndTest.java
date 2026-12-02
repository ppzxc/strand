package io.github.ppzxc.strand.integration.app;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class CredentialCloseAfterEndTest {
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
    void actionsAfterTheConnectionEndedDoNothing(final RigKind kind) {
        final CredentialPair pair = new CredentialPair(closeables, kind);
        pair.onServer(AppTypes.Connection::revokeCredential);
        pair.clientNotice();
        pair.serverNotice();
        pair.onServer(AppTypes.Connection::expireCredential);
        pair.onServer(AppTypes.Connection::revokeCredential);
        pair.onServer(AppTypes.Connection::closeExcessiveUse);
        final long serverError = pair.serverNotice().errorCode();
        final long clientError = pair.clientNotice().errorCode();
        assertSoftly(softly -> {
            softly.assertThat(serverError).isEqualTo(CredentialPair.UNAUTHENTICATED);
            softly.assertThat(clientError).isEqualTo(CredentialPair.UNAUTHENTICATED);
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void actionsAfterSendingCloseKeepTheFirstReason(final RigKind kind) {
        final CredentialPair pair = new CredentialPair(closeables, kind);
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
        final CredentialPair pair = new CredentialPair(closeables, kind);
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
        final CredentialPair pair = new CredentialPair(closeables, kind);
        assertSoftly(softly -> {
            softly.assertThatThrownBy(() -> pair.onClient(AppTypes.Connection::expireCredential))
                    .isInstanceOf(IllegalStateException.class);
            softly.assertThatThrownBy(() -> pair.onClient(AppTypes.Connection::revokeCredential))
                    .isInstanceOf(IllegalStateException.class);
            pair.onClient(AppTypes.Connection::closeExcessiveUse);
            softly.assertThat(pair.serverNotice().errorCode()).isEqualTo(CredentialPair.EXCESSIVE_USE);
        });
    }
}
