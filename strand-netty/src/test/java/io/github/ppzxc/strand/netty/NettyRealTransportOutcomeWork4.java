package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import java.util.OptionalLong;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyRealTransportOutcomeWork4 extends NettyRealTransportOutcomeWork3 {
    void receiveCancelledFrameAndProbeConnection(final SoftAssertions softly)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRealRig.awaitTrue(() -> rig.serverHighWater(Resource.INCOMING_BYTES) >= BIG.length);
        final IncomingRequest request = rig.pollReceived(1, TimeUnit.SECONDS);
        if (request != null) {
            softly.assertThat(request.payload()).hasSize(BIG.length);
            awaitEnded(request);
            softly.assertThat(request.ended().resultNow().isPeerReset()).isTrue();
            softly.assertThat(request.ended().resultNow().errorCode()).isEqualTo(OptionalLong.of(CANCEL_CODE));
        }
        NettyRealRig.awaitTrue(() -> rig.serverCurrentUsage(Resource.INCOMING_REQUESTS) == 0);
        awaitProbeConnection(softly);
    }
}
