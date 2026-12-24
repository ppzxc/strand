package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.EOFException;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyEngineConnectionEndTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void closingTheConnectionLetsPendingStreamsFinishThenBothSidesAreToldItWasAClose()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineConnectionEndSupport.client());
        final RequestHandle pending = NettyEngineConnectionEndSupport.sendAndAwaitPeer(rig);

        rig.local().closeConnection();
        rig.loop().settleLoop();
        softly.assertThat(pending.result().isDone()).isFalse();

        rig.peer().respond(rig.peer().requestStreams().get(0), 0, new byte[] {7});
        softly.assertThat(NettyEngineConnectionEndSupport.result(rig, pending))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(0, Certainty.RESPONSE);

        rig.peer().awaitEnded();
        rig.peer().hangsUp();
        final CloseNotice notice = NettyEngineConnectionEndSupport.notice(rig);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.LOCAL);
        softly.assertThat(rig.peer().eventKinds()).contains(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void aRequestIssuedWhileClosingEndsWithTheUnavailableResultNotAnException()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineConnectionEndSupport.client());
        final RequestHandle pending = NettyEngineConnectionEndSupport.sendAndAwaitPeer(rig);
        rig.local().closeConnection();
        rig.loop().settleLoop();

        final RequestHandle late = NettyEngineConnectionEndSupport.send(rig);

        softly.assertThat(NettyEngineConnectionEndSupport.result(rig, late))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertThat(pending.result().isDone()).isFalse();
        softly.assertAll();
    }

    @Test
    void cancellingWhileClosingEndsWithTheCancelledResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyEngineRig rig = closeables.track(NettyEngineConnectionEndSupport.client());
        final RequestHandle pending = NettyEngineConnectionEndSupport.sendAndAwaitPeer(rig);
        rig.local().closeConnection();
        rig.loop().settleLoop();

        pending.cancel();

        final RequestResult outcome = NettyEngineConnectionEndSupport.result(rig, pending);
        assertThat(outcome)
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.CANCELLED, Certainty.UNKNOWN);
    }

    @Test
    void whenThePeerDropsTheConnectionTheNoticeCarriesTheEndOfStreamException()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineConnectionEndSupport.client());
        final RequestHandle pending = NettyEngineConnectionEndSupport.sendAndAwaitPeer(rig);

        rig.peer().hangsUp();

        final CloseNotice notice = NettyEngineConnectionEndSupport.notice(rig);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isInstanceOf(EOFException.class);
        softly.assertThat(NettyEngineConnectionEndSupport.result(rig, pending))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void whenThePeerHangsUpWhileClosingTheNoticeIsOneDisconnectWithTheEndOfStreamException()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineConnectionEndSupport.client());
        final RequestHandle pending = NettyEngineConnectionEndSupport.sendAndAwaitPeer(rig);
        rig.local().closeConnection();
        rig.loop().settleLoop();

        rig.peer().hangsUp();

        final CloseNotice notice = NettyEngineConnectionEndSupport.notice(rig);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isInstanceOf(EOFException.class);
        softly.assertThat(NettyEngineConnectionEndSupport.result(rig, pending))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void aReadFailureIsCarriedInTheNotice()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineConnectionEndSupport.client());
        final IOException failure = new IOException("읽기 실패");

        rig.loop().fireReadFailure(failure);

        final CloseNotice notice = NettyEngineConnectionEndSupport.notice(rig);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).containsSame(failure);
        softly.assertAll();
    }

    @Test
    void aWriteFailureIsCarriedInTheNotice()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineConnectionEndSupport.client());
        rig.testChannel().failWrites();

        NettyEngineConnectionEndSupport.send(rig);

        final CloseNotice notice = NettyEngineConnectionEndSupport.notice(rig);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isInstanceOf(IOException.class);
        softly.assertAll();
    }

    @Test
    void afterTheCloseExchangeTheEngineClosesOnlyItsOutputAndEndsOnceThePeerHangsUp()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineConnectionEndSupport.client());

        rig.local().closeConnection();

        rig.peer().awaitEnded();
        softly.assertThat(rig.local().closed()).isFalse();

        rig.peer().hangsUp();

        final CloseNotice notice = NettyEngineConnectionEndSupport.notice(rig);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aReadFailureAfterClosedIsNotANewNotice()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineConnectionEndSupport.client());
        rig.local().closeConnection();
        rig.peer().awaitEnded();

        rig.loop().fireReadFailure(new IOException("읽기 실패"));

        final CloseNotice notice = NettyEngineConnectionEndSupport.notice(rig);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aWriteFailureRightAfterClosedIsNeitherInTheNoticeNorANewOne()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineConnectionEndSupport.client());
        rig.testChannel().failWrites();

        rig.peer().close(0);
        rig.loop().tick(NettyEngineConnectionEndSupport.FINISH_MS + 5);

        final CloseNotice notice = NettyEngineConnectionEndSupport.notice(rig);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }
}
