package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NettyRealOutputReferenceTest {
    private static final byte[] BIG = new byte[900 * 1024];

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aCancelledRequestKeepsItsBytesReservedWhileItsFrameIsPartiallyWrittenAndReturnsThemOnceTheFrameIsOut(
            final boolean tls) throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRealRig realRig = new NettyRealRig(tls)) {
            realRig.relay().pause();
            final long stallsBefore = realRig.channel().stallCount();
            final RequestHandle big = realRig.local().request(Request.of(AppFixture.TYPE, BIG));
            realRig.awaitStalls(stallsBefore + 1);
            final SoftAssertions softly = new SoftAssertions();

            big.cancel();
            NettyRigSupport.awaitTrue(() -> realRig.local().isDone(big));

            final int status = realRig.local().resultOf(big).status();
            softly.assertThat(status).isEqualTo(Status.CANCELLED);
            softly.assertThat(realRig.local().used(Resource.OUTGOING_REQUESTS)).isZero();
            softly.assertThat(realRig.local().used(Resource.OUTGOING_BYTES)).isEqualTo(BIG.length);

            realRig.relay().resume();
            NettyRigSupport.awaitTrue(() -> realRig.local().used(Resource.OUTGOING_BYTES) == 0);

            softly.assertThat(realRig.local().used(Resource.OUTGOING_REQUESTS)).isZero();
            softly.assertThat(realRig.local().highWater(Resource.OUTGOING_BYTES))
                    .isEqualTo(BIG.length);
            softly.assertAll();
        }
    }
}
