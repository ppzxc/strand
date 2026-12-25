package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.netty.internal.StrandServerChannel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.SocketChannel;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyAcceptFailureNoticeTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    final AppFixture fixture = closeables.track(AppFixture.plain());
    final List<String> notified = new CopyOnWriteArrayList<>();
    final AtomicBoolean rejecting = new AtomicBoolean();
    final NettyAcceptFailureSupport support = new NettyAcceptFailureSupport(closeables, fixture, notified, rejecting);

    @Test
    void onlyTheFirstFailureOfAStreakIsNotifiedUntilAnAcceptSucceeds() throws IOException {
        final SoftAssertions softly = new SoftAssertions();
        final EmbeddedChannel listening = support.embeddedListener();

        NettyAcceptFailureSupport.fail(listening.pipeline(), "first");
        softly.assertThat(notified).as("알림은 앱 실행기에서 부른다").isEmpty();
        support.runAppTasks();
        NettyAcceptFailureSupport.fail(listening.pipeline(), "second");
        support.runAppTasks();
        softly.assertThat(notified).containsExactly("first");

        listening.pipeline().fireChannelRead(support.acceptedSocket());
        NettyAcceptFailureSupport.fail(listening.pipeline(), "third");
        support.runAppTasks();

        softly.assertThat(notified).containsExactly("first", "third");
        softly.assertAll();
    }

    @Test
    void aSecondNotificationWaitsForTheOneInFlight() throws IOException {
        final SoftAssertions softly = new SoftAssertions();
        final EmbeddedChannel listening = support.embeddedListener();

        NettyAcceptFailureSupport.fail(listening.pipeline(), "first");
        listening.pipeline().fireChannelRead(support.acceptedSocket());
        NettyAcceptFailureSupport.fail(listening.pipeline(), "while the first is in flight");
        support.runAppTasks();
        softly.assertThat(notified).containsExactly("first");

        NettyAcceptFailureSupport.fail(listening.pipeline(), "after the first returned");
        support.runAppTasks();

        softly.assertThat(notified).containsExactly("first", "after the first returned");
        softly.assertAll();
    }

    @Test
    void aRejectedNotificationIsRetriedAtTheNextFailure() {
        final EmbeddedChannel listening = support.embeddedListener();

        rejecting.set(true);
        NettyAcceptFailureSupport.fail(listening.pipeline(), "rejected");
        rejecting.set(false);
        NettyAcceptFailureSupport.fail(listening.pipeline(), "retried");
        support.runAppTasks();

        assertThat(notified).containsExactly("retried");
    }

    @Test
    void aThrowingCallbackDoesNotStopLaterNotifications() throws IOException {
        final EmbeddedChannel listening = support.embeddedListener();

        NettyAcceptFailureSupport.fail(listening.pipeline(), "throw");
        support.runAppTasks();
        listening.pipeline().fireChannelRead(support.acceptedSocket());
        NettyAcceptFailureSupport.fail(listening.pipeline(), "next");
        support.runAppTasks();

        assertThat(notified).containsExactly("throw", "next");
    }

    @Test
    void errorsOtherThanAFailedAcceptAreNotNotified() {
        final SoftAssertions softly = new SoftAssertions();
        final EmbeddedChannel listening = support.embeddedListener();
        final ChannelHandlerContext context = listening.pipeline().firstContext();
        final NettyStrandServer.Admission.Acceptor acceptor = (NettyStrandServer.Admission.Acceptor) context.handler();

        acceptor.exceptionCaught(context, new IllegalStateException("not an accept failure"));
        softly.assertThat(listening.close().isSuccess()).isTrue();
        acceptor.exceptionCaught(context, new ClosedChannelException());
        support.runAppTasks();

        softly.assertThat(notified).isEmpty();
        softly.assertAll();
    }

    @Test
    void anAcceptedSocketWithoutAPeerAddressIsClosedWithoutPausingAccepts() throws IOException {
        final SoftAssertions softly = new SoftAssertions();
        final EmbeddedChannel listening = support.embeddedListener();
        final SocketChannel unconnected = closeables.track(SocketChannel.open());

        listening.pipeline().fireChannelRead(unconnected);
        support.runAppTasks();

        softly.assertThat(unconnected.isOpen()).isFalse();
        softly.assertThat(listening.config().isAutoRead()).isTrue();
        softly.assertThat(notified).isEmpty();
        softly.assertAll();
    }

    @Test
    void aListeningSocketNotifiesOnceAndAgainAfterARealClientIsAccepted()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NettyStrandServer server = AppSupport.acceptingServer(fixture)
                .handler(r -> {})
                .onAcceptFailure(support::record)
                .build();
        final StrandServerChannel listening = new StrandServerChannel();
        listening.pipeline().addLast(server.new Admission(AppSupport.anyLoopback(), Transport.tcp()).new Acceptor());
        AppFixture.get(fixture.loops().nextEventLoop().register(listening));
        AppFixture.get(listening.bind(AppSupport.anyLoopback()));

        NettyAcceptFailureSupport.failOnLoop(listening, "first");
        AppSupport.awaitTrue(() -> notified.size() == 1);
        NettyAcceptFailureSupport.failOnLoop(listening, "second");
        closeables.track(AppFixture.get(fixture.clientBuilder().build().connect(listening.localAddress()))::abort);
        AppSupport.awaitTrue(() -> {
            listening
                    .pipeline()
                    .channel()
                    .eventLoop()
                    .execute(() -> NettyAcceptFailureSupport.fail(listening.pipeline(), "third"));
            return notified.size() == 2;
        });

        assertThat(notified).containsExactly("first", "third");
    }
}
