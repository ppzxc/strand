package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyEngineConnectionEndMoreTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void closeAndEndOfStreamReadTogetherAreOneCloseNoticeWithoutAnIoException()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineConnectionEndSupport.client());
        rig.peer().close(0);
        rig.peer().hangsUp();

        final CloseNotice notice = NettyEngineConnectionEndSupport.notice(rig);

        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }

    @Test
    void anInputTheEndpointRejectsEndsTheConnectionAndPendingRequestsGetTheCoreResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineConnectionEndSupport.client());
        final RequestHandle pending = NettyEngineConnectionEndSupport.sendAndAwaitPeer(rig);

        rig.loop().inject(new byte[] {0, 0, 0, 1, 0, 0, 0, 0});
        rig.loop().tick(NettyEngineConnectionEndSupport.FINISH_MS + 5);

        final CloseNotice notice = NettyEngineConnectionEndSupport.notice(rig);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.LOCAL);
        softly.assertThat(NettyEngineConnectionEndSupport.result(rig, pending))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void aRequestOverThePeersConcurrentStreamLimitEndsAtOnceWithUnavailableAndNotProcessed()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineRig.client(
                new NettyEngineRig.Tuning().peerConfig(config -> config.maxConcurrentStreams(1))));
        final RequestHandle first = NettyEngineConnectionEndSupport.sendAndAwaitPeer(rig);

        final RequestHandle second = NettyEngineConnectionEndSupport.send(rig);

        softly.assertThat(NettyEngineConnectionEndSupport.result(rig, second))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertThat(first.result().isDone()).isFalse();
        softly.assertThat(rig.local().closed()).isFalse();
        softly.assertAll();
    }
}
