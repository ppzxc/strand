package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyEngineBlockedWriteTest extends NettyEngineBlockedWriteWork2 {
    @Test
    void aPeerThatDoesNotReadEndsTheConnectionWhenTheAckWaitRunsOut()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyEngineRig rig = NettyEngineRig.client(tuning())) {
            final NettyEngineRig.StubChannel channel = rig.testChannel();
            final NettyStrandConnection connection = rig.testConnection();
            channel.capacity(10);
            final RequestHandle handle = send(connection);
            rig.awaitStalls(1);

            softly.assertThat(unresponsiveNoticeAfterTheAckWait(rig))
                    .extracting(CloseNotice::kind, CloseNotice::errorCode)
                    .containsExactly(CloseNotice.Kind.ERROR_CLOSE, UNRESPONSIVE_CODE);

            softly.assertThat(rig.result(handle.result()).status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(handle.result().resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
        }
        softly.assertAll();
    }

    @Test
    void theIdlePingIsDueOnScheduleWhileTheWriteIsBlocked()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyEngineRig rig = NettyEngineRig.client(tuning())) {
            final NettyEngineRig.StubChannel channel = rig.testChannel();
            channel.capacity(0);

            final CloseNotice notice = unresponsiveNoticeAfterTheAckWait(rig);
            assertThat(notice)
                    .extracting(CloseNotice::kind, CloseNotice::errorCode)
                    .containsExactly(CloseNotice.Kind.ERROR_CLOSE, UNRESPONSIVE_CODE);
        }
    }

    @Test
    void aRequestDeadlineStillPassesWhileTheWriteIsBlockedAfterAPartialWrite()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyEngineRig rig = NettyEngineRig.client(tuning())) {
            final NettyEngineRig.StubChannel channel = rig.testChannel();
            final NettyStrandConnection connection = rig.testConnection();
            channel.capacity(10);
            final RequestHandle handle = connection.request(
                    Request.of(NettyEngineRig.TYPE, BODY), RequestOptions.deadlineAfter(Duration.ofMillis(100)));
            rig.awaitStalls(1);

            rig.tick(100);
            softly.assertThat(handle.result().isDone()).isFalse();

            rig.tick(5);
            softly.assertThat(rig.result(handle.result()).status()).isEqualTo(Status.DEADLINE_EXCEEDED);
            softly.assertThat(handle.result().resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
        }
        softly.assertAll();
    }

    @Test
    void aRequestDeadlineThatPassesBeforeAnyByteWasWrittenIsNotProcessed()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyEngineRig rig = NettyEngineRig.client(tuning())) {
            final NettyEngineRig.StubChannel channel = rig.testChannel();
            final NettyStrandConnection connection = rig.testConnection();
            channel.capacity(0);
            final RequestHandle handle = connection.request(
                    Request.of(NettyEngineRig.TYPE, BODY), RequestOptions.deadlineAfter(Duration.ofMillis(100)));
            rig.awaitStalls(1);

            rig.tick(105);

            softly.assertThat(rig.result(handle.result()).status()).isEqualTo(Status.DEADLINE_EXCEEDED);
            softly.assertThat(handle.result().resultNow().certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        }
        softly.assertAll();
    }

    @Test
    void timeThatFlowedWhileBlockedIsNotAdvancedAgainWhenTheBlockClears()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyEngineRig rig = NettyEngineRig.client(tuning())) {
            final NettyEngineRig.StubChannel channel = rig.testChannel();
            final NettyStrandConnection connection = rig.testConnection();
            channel.capacity(0);
            final RequestHandle handle = send(connection);
            rig.awaitStalls(1);
            rig.tick(ACK_TIMEOUT_MS - ackSlice.toMillis());

            channel.addCapacity(PLENTY);
            final long stream = rig.awaitPeerRequests(1).get(0);
            rig.tick(ACK_TIMEOUT_MS - ackSlice.toMillis());

            softly.assertThat(rig.closed()).isFalse();
            softly.assertThat(rig.peerRequestStreams()).hasSize(1);
            rig.peerRespond(stream, 0, new byte[] {1});
            softly.assertThat(rig.result(handle.result()).certainty()).isEqualTo(Certainty.RESPONSE);
        }
        softly.assertAll();
    }

    @Test
    void thePeersMessagesAreStillReadWhileTheWriteIsBlocked()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        try (NettyEngineRig rig = NettyEngineRig.server(received::add, tuning())) {
            rig.testChannel().capacity(0);
            rig.requestPeer(new byte[] {1});

            assertThat(received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isNotNull();
        }
    }

    @Test
    void commandsFromOtherThreadsAreHandledWhileTheWriteIsBlocked()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyEngineRig rig = NettyEngineRig.client(tuning())) {
            final NettyEngineRig.StubChannel channel = rig.testChannel();
            final NettyStrandConnection connection = rig.testConnection();
            channel.capacity(0);

            final RequestHandle pending = send(connection);
            rig.awaitStalls(1);
            connection.close();
            rig.settleLoop();
            softly.assertThat(pending.result().isDone()).isFalse();

            connection.abort();

            softly.assertThat(rig.result(pending.result()).status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(rig.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        }
        softly.assertAll();
    }

    @Test
    void aWriteFailureWhileBlockedEndsTheConnectionAndTheWaitingRequest()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyEngineRig rig = NettyEngineRig.client(tuning())) {
            final NettyEngineRig.StubChannel channel = rig.testChannel();
            final NettyStrandConnection connection = rig.testConnection();
            channel.capacity(10);
            final RequestHandle handle = send(connection);
            rig.awaitStalls(1);

            channel.failWrites();
            channel.addCapacity(PLENTY);

            softly.assertThat(rig.result(handle.result()).status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(handle.result().resultNow().certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(rig.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        }
        softly.assertAll();
    }
}
