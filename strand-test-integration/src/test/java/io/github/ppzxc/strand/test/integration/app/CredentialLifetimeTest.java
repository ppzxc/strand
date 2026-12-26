package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CredentialLifetimeTest {
    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    private static AppTypes.Connection connect(final AppRig rig, final AppRig.ServerSetup setup) {
        final AppTypes.Server server = rig.server(setup.handler(in -> in.respond(Status.OK, in.payload())));
        final AppTypes.Client client = rig.client();
        final AppTypes.Listener listener = AppWait.get(server.listen());
        return AppWait.get(client.connect(listener.address()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void clientReadsTheLifetimeTheServerAnnounced(final RigKind kind) {
        final AppTypes.Connection connection =
                connect(closeables.track(kind.open()), new AppRig.ServerSetup().credentialLifetime(300));

        assertThat(connection.credentialLifetime()).hasValue(300);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void theMaximumUnsignedLifetimeIsReadAndKeepsTheConnectionOpen(final RigKind kind) {
        final AppRig rig = closeables.track(kind.open());
        final AppTypes.Connection connection = connect(rig, new AppRig.ServerSetup().credentialLifetime(0xFFFF_FFFFL));

        assertSoftly(softly -> {
            softly.assertThat(connection.credentialLifetime()).hasValue(0xFFFF_FFFFL);
            final RequestResult result = rig.result(connection
                    .request(Request.of(TYPE, new byte[] {1}), RequestOptions.noDeadline())
                    .result());
            softly.assertThat(result.status()).isEqualTo(Status.OK);
            softly.assertThat(connection.closed().isDone()).isFalse();
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void clientSeesNoLifetimeWhenTheServerAnnouncedNone(final RigKind kind) {
        final AppTypes.Connection connection = connect(closeables.track(kind.open()), new AppRig.ServerSetup());

        assertThat(connection.credentialLifetime()).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void theServerClosesTheConnectionByItselfWhenTheLifetimeIsOver(final RigKind kind) {
        final AppRig rig = closeables.track(kind.open());
        final long startedAt = System.nanoTime();
        final AppTypes.Connection connection = connect(rig, new AppRig.ServerSetup().credentialLifetime(1));

        final CloseNotice notice = rig.result(connection.closed());
        final long elapsedNanos = System.nanoTime() - startedAt;
        assertSoftly(softly -> {
            softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
            softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
            softly.assertThat(elapsedNanos).isGreaterThanOrEqualTo(TimeUnit.SECONDS.toNanos(1));
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void expiryDuringASlowHandlerFactoryFailsPreparationOnceAndDisposesTheLateHandler(final RigKind kind) {
        final AppRig rig = closeables.track(kind.open());
        final CountDownLatch releaseFactory = new CountDownLatch(1);
        final AtomicInteger failures = new AtomicInteger();
        final AtomicInteger disposals = new AtomicInteger();
        final AppTypes.Connection connection = connect(
                rig,
                new AppRig.ServerSetup()
                        .credentialLifetime(1)
                        .onConnectionFailure(failures::incrementAndGet)
                        .factory(accepted -> {
                            releaseFactory.await();
                            return new AppTypes.Prepared(request -> {}, disposals::incrementAndGet);
                        }));

        final CloseNotice notice = rig.result(connection.closed());
        AppWait.awaitTrue(() -> failures.get() > 0);
        final int earlyDisposals = disposals.get();
        releaseFactory.countDown();
        AppWait.awaitTrue(() -> disposals.get() > 0);
        assertSoftly(softly -> {
            softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
            softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
            softly.assertThat(earlyDisposals).isZero();
            softly.assertThat(disposals).hasValue(1);
            softly.assertThat(failures).hasValue(1);
        });
    }
}
