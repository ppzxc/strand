package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.UnknownHostException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyConnectAttemptMoreTest extends NettyConnectAttemptWork4 {
    @Test
    void aPeerRequestCoalescedWithTheAuthAckInOneReadNeverReachesTheClientHandlerAfterTheRejectedNotification()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final AtomicInteger handled = new AtomicInteger();
        try (CoalescingPeer peer = new CoalescingPeer(AppFixture.TYPE)) {
            final NettyStrandClient client = clientFixture
                    .clientBuilder()
                    .handler(request -> {
                        handled.incrementAndGet();
                        request.respond(Status.OK, new byte[0]);
                    })
                    .build();
            clientFixture.rejectNextReadyNotification();
            final InetSocketAddress addr = peer.address();

            final PreparationFailure failure = failureOf(client.connectAttempt(addr));
            Thread.sleep(300);

            softly.assertThat(rootCauses(failure.cause())).anyMatch(t -> t instanceof RejectedExecutionException);
            softly.assertThat(handled).hasValue(0);
            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        }
        softly.assertAll();
    }

    @Test
    void aPeerRequestArrivingAfterTheRejectedReadyNotificationNeverReachesTheClientHandler()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final AtomicInteger handled = new AtomicInteger();
        final CountDownLatch stop = new CountDownLatch(1);
        final NettyStrandServer app = accepting(server)
                .handlerFactory(connection -> {
                    final Thread sender = new Thread(() -> {
                        try {
                            while (!stop.await(1, TimeUnit.MILLISECONDS)) {
                                requestEmpty(connection);
                            }
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                    });
                    sender.setDaemon(true);
                    sender.start();
                    return PreparedHandler.of(request -> {});
                })
                .build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture
                .clientBuilder()
                .handler(request -> {
                    handled.incrementAndGet();
                    request.respond(Status.OK, new byte[0]);
                })
                .build();
        clientFixture.rejectNextReadyNotification();

        final PreparationFailure failure = failureOf(client.connectAttempt(AppFixture.loopback(listener)));
        Thread.sleep(300);
        stop.countDown();

        softly.assertThat(rootCauses(failure.cause())).anyMatch(t -> t instanceof RejectedExecutionException);
        softly.assertThat(handled).hasValue(0);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        softly.assertAll();
    }

    @Test
    void aResolverThatFindsNoAddressFailsTheConnectionStageAsAnUnknownHost()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandClient client =
                fixture.clientBuilder().resolver(host -> new InetAddress[0]).build();

        final PreparationFailure failure = failureOf(client.connectAttempt(InetSocketAddress.createUnresolved("h", 9)));

        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isInstanceOf(UnknownHostException.class);
        awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
        softly.assertAll();
    }

    @Test
    void aResolverThatReturnsNothingIsTreatedAsFindingNoAddress()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandClient client =
                fixture.clientBuilder().resolver(host -> new InetAddress[0]).build();

        final PreparationFailure failure = failureOf(client.connectAttempt(InetSocketAddress.createUnresolved("h", 9)));

        assertThat(failure.cause()).isInstanceOf(UnknownHostException.class);
    }

    @Test
    void repeatingACancelBeforeTheAttemptEndsIsAcceptedAgainWithoutExtraEffect()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch hold = new CountDownLatch(1);
        final NettyStrandClient client = fixture.clientBuilder()
                .resolver(host -> {
                    entered.countDown();
                    try {
                        hold.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return new InetAddress[] {InetAddress.getLoopbackAddress()};
                })
                .build();
        final NettyConnectAttempt attempt = client.connectAttempt(InetSocketAddress.createUnresolved("slow", 9));
        softly.assertThat(entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();

        softly.assertThat(attempt.cancel()).isTrue();
        attempt.cancel();

        softly.assertThat(failureOf(attempt).cause()).isInstanceOf(ConnectionAttemptCancelledException.class);
        hold.countDown();
        softly.assertThat(attempt.cancel()).isFalse();
        softly.assertAll();
    }

    @Test
    void aServerWhoseExecutorRejectsTheReadyNotificationKeepsTheConnection()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer app = accepting(server)
                .handlerFactory(connection -> PreparedHandler.of(request -> request.respond(Status.OK, new byte[0])))
                .build();
        final Listener listener = listen(app);
        server.rejectExecutorTaskNumber(4);

        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));

        assertThat(clientFixture
                        .requestWhenServed(connection, Request.of(AppFixture.TYPE, new byte[0]))
                        .status())
                .isEqualTo(Status.OK);
        connection.abort();
    }

    @Test
    void cancellingWhileTheTcpConnectIsPendingEndsTheAttemptAsCancelledAndClosesTheChannel()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        try (ServerSocket silent = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                Socket first = new Socket(InetAddress.getLoopbackAddress(), silent.getLocalPort());
                Socket second = new Socket()) {
            softly.assertThat(first.isConnected()).isTrue();
            second.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), silent.getLocalPort()), 1000);
            final NettyStrandClient client = fixture.clientBuilder().build();
            final NettyConnectAttempt attempt = client.connectAttempt(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), silent.getLocalPort()));
            Thread.sleep(300);

            softly.assertThat(attempt.cancel()).isTrue();

            softly.assertThat(failureOf(attempt).cause()).isInstanceOf(ConnectionAttemptCancelledException.class);
            AppFixture.get(attempt.transportReleased());
            softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                    .isZero();
        }
        softly.assertAll();
    }
}
