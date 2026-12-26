package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.TrackedResources;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NettyStartFailureTest {
    private static final Duration PREPARATION = Duration.ofSeconds(2);

    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    final AtomicBoolean exhausted = new AtomicBoolean();
    final EventLoopGroup withoutThreads = new NioEventLoopGroup(2, this::newThread);
    final EventLoopGroup withoutLoops = new NettyStartFailureSupport.ExhaustibleGroup(exhausted);
    final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();

    @BeforeEach
    void trackGroups() {
        closeables.track(() -> NettyStartFailureSupport.shutdown(withoutThreads));
        closeables.track(() -> NettyStartFailureSupport.shutdown(withoutLoops));
        closeables.track(() -> exhausted.set(false));
    }

    @Test
    void anAcceptedConnectionWhoseThreadCannotStartIsReportedOnceAndReturnsEverything()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyStrandServer server = server(withoutThreads);
        final Listener listener = AppSupport.listen(closeables, server);
        final AppFixture clients = closeables.track(AppFixture.plain());
        final NettyStrandClient client = clients.clientBuilder().build();

        exhausted.set(true);
        softly.assertThat(NettyStartFailureSupport.readAfterConnect(listener)).isEqualTo(-1);
        final PreparationFailure failure = nextFailure();
        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isInstanceOf(OutOfMemoryError.class);
        AppSupport.awaitTrue(() -> NettyStartFailureSupport.used(server::resourceUsage) == 0);
        AppSupport.connect(closeables, client, listener);
        exhausted.set(false);
        AppSupport.connect(closeables, client, listener);
        NettyStartFailureSupport.runTasksLeftIn(withoutThreads, PREPARATION);

        softly.assertThat(failures).isEmpty();
        softly.assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isEqualTo(2);
        softly.assertAll();
    }

    @Test
    void anAcceptedConnectionWithoutAnEventLoopIsReportedOnceAndReturnsEverything()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyStrandServer server = server(withoutLoops);
        final Listener listener = AppSupport.listen(closeables, server);
        final AppFixture clients = closeables.track(AppFixture.plain());

        exhausted.set(true);
        softly.assertThat(NettyStartFailureSupport.readAfterConnect(listener)).isEqualTo(-1);
        final PreparationFailure failure = nextFailure();
        exhausted.set(false);

        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).hasMessage("no event loop");
        softly.assertThat(NettyStartFailureSupport.used(server::resourceUsage)).isZero();
        AppSupport.connect(closeables, clients.clientBuilder().build(), listener);
        softly.assertThat(failures).isEmpty();
        softly.assertAll();
    }

    @Test
    void aConnectWhoseThreadCannotStartFailsOnceAndReturnsEverything()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandClient client = fixture.clientBuilder()
                .eventLoopGroup(withoutThreads)
                .preparationDeadline(PREPARATION)
                .build();

        exhausted.set(true);
        final NettyConnectAttempt attempt = client.connectAttempt(AppSupport.anyLoopback());
        softly.assertThat(attempt.result().await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
        softly.assertThat(attempt.result().cause())
                .isInstanceOf(PreparationFailedException.class)
                .hasCauseInstanceOf(OutOfMemoryError.class);
        softly.assertThat(attempt.transportReleased().await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
        exhausted.set(false);
        NettyStartFailureSupport.runTasksLeftIn(withoutThreads, PREPARATION);

        softly.assertThat(NettyStartFailureSupport.used(client::resourceUsage)).isZero();
        softly.assertAll();
    }

    private Thread newThread(final Runnable task) {
        if (exhausted.get()) {
            throw new OutOfMemoryError("unable to create native thread");
        }
        return new Thread(task, "start-failure-loop");
    }

    private NettyStrandServer server(final EventLoopGroup group) {
        return AppSupport.acceptingServer(closeables.track(AppFixture.plain()))
                .eventLoopGroup(group)
                .preparationDeadline(PREPARATION)
                .handler(request -> {})
                .onConnectionFailure(failures::add)
                .build();
    }

    private PreparationFailure nextFailure() throws InterruptedException {
        return Objects.requireNonNull(failures.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS), "알림이 없다");
    }
}
