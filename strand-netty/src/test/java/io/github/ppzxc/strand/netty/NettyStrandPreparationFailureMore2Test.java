package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.CloseNotice.Kind;
import io.github.ppzxc.strand.api.CloseNotice.Sender;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class NettyStrandPreparationFailureMore2Test extends NettyStrandPreparationFailureWork2 {
    @Test
    void aFactoryThatReturnsNothingIsAFactoryStageFailure()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(fixture(false));
        final BlockingQueue<PreparationFailure> serverFailures = new LinkedBlockingQueue<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> null)
                .onConnectionFailure(serverFailures::add)
                .build();
        final Listener listener = listen(server);

        AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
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
        final AppFixture fixture = closeables.track(fixture(false));
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.rejected())
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);

        final PreparationFailure failure = failureOf(
                AppFixture.completionOf(fixture.clientBuilder().build().connect(AppFixture.loopback(listener))));

        softly.assertThat(failure.cause()).isInstanceOfSatisfying(ConnectionEndedException.class, cause -> {
            final CloseNotice notice = cause.notice();
            softly.assertThat(notice.kind()).isEqualTo(Kind.ERROR_CLOSE);
            softly.assertThat(notice.errorCode()).isEqualTo(7);
            softly.assertThat(notice.sender()).hasValue(Sender.PEER);
        });
        softly.assertAll();
    }
}
