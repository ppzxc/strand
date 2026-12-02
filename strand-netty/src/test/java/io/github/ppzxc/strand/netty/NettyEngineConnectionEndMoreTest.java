package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyEngineConnectionEndMoreTest extends NettyEngineConnectionEndWork3 {
    @Test
    void closeAndEndOfStreamReadTogetherAreOneCloseNoticeWithoutAnIoException()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        client();
        rig.peerClose(0);
        rig.peerHangsUp();

        final CloseNotice notice = notice();

        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }

    @Test
    void anInputTheEndpointRejectsEndsTheConnectionAndPendingRequestsGetTheCoreResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        client();
        final RequestHandle pending = sendAndAwaitPeer();

        rig.inject(new byte[] {0, 0, 0, 1, 0, 0, 0, 0});
        rig.tick(FINISH_MS + 5);

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.LOCAL);
        softly.assertThat(result(pending))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void aRequestOverThePeersConcurrentStreamLimitEndsAtOnceWithUnavailableAndNotProcessed()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(new NettyEngineRig.Tuning().peerConfig(config -> config.maxConcurrentStreams(1)));
        final RequestHandle first = sendAndAwaitPeer();

        final RequestHandle second = send();

        softly.assertThat(result(second))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertThat(first.result().isDone()).isFalse();
        softly.assertThat(rig.closed()).isFalse();
        softly.assertAll();
    }
}
