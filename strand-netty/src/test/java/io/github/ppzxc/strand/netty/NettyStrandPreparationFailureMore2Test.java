package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.CloseNotice.Kind;
import io.github.ppzxc.strand.api.CloseNotice.Sender;
import io.github.ppzxc.strand.core.TrackedResources;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyStrandPreparationFailureMore2Test {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    @SuppressWarnings("NullAway")
    void aFactoryThatReturnsNothingIsAFactoryStageFailure()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(false));
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> null)
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = AppSupport.listen(closeables, server);

        AppFixture.get(fixture.clientBuilder().build().connect(AppSupport.loopback(listener)));
        final PreparationFailure failure = serverFailures.poll(15, TimeUnit.SECONDS);

        softly.assertThat(failure).isNotNull();
        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
        softly.assertThat(failure.cause()).isInstanceOf(IllegalStateException.class);
        softly.assertAll();
    }

    @Test
    void thePeerEndedDuringPreparationIsKeptAsTheCloseNotice()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandPreparationFailureSupport.fixture(false));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.rejected())
                .handler(r -> {})
                .build();
        final Listener listener = AppSupport.listen(closeables, server);

        final PreparationFailure failure = NettyStrandPreparationFailureSupport.failureOf(
                AppSupport.completionOf(fixture.clientBuilder().build().connect(AppSupport.loopback(listener))));

        softly.assertThat(failure.cause()).isInstanceOfSatisfying(ConnectionEndedException.class, cause -> {
            final CloseNotice notice = cause.notice();
            softly.assertThat(notice.kind()).isEqualTo(Kind.ERROR_CLOSE);
            softly.assertThat(notice.errorCode()).isEqualTo(7);
            softly.assertThat(notice.sender()).hasValue(Sender.PEER);
        });
        softly.assertAll();
    }
}
