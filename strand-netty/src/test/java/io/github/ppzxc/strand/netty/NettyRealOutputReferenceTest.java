package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@NullMarked
class NettyRealOutputReferenceTest {
    private static final byte[] BIG = new byte[900 * 1024];

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aCancelledRequestKeepsItsBytesReservedWhileItsFrameIsPartiallyWrittenAndReturnsThemOnceTheFrameIsOut(
            final boolean tls) throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRealRig realRig = new NettyRealRig(tls)) {
            realRig.pauseWrites();
            final long stallsBefore = realRig.stalledWrites();
            final RequestHandle big = realRig.request(Request.of(AppFixture.TYPE, BIG));
            realRig.awaitStalls(stallsBefore + 1);
            final SoftAssertions softly = new SoftAssertions();

            big.cancel();
            NettyRealRig.awaitTrue(() -> realRig.isDone(big));

            final int status = realRig.resultOf(big).status();
            softly.assertThat(status).isEqualTo(Status.CANCELLED);
            softly.assertThat(realRig.used(Resource.OUTGOING_REQUESTS)).isZero();
            softly.assertThat(realRig.used(Resource.OUTGOING_BYTES)).isEqualTo(BIG.length);

            realRig.resumeWrites();
            NettyRealRig.awaitTrue(() -> realRig.used(Resource.OUTGOING_BYTES) == 0);

            softly.assertThat(realRig.used(Resource.OUTGOING_REQUESTS)).isZero();
            softly.assertThat(realRig.highWater(Resource.OUTGOING_BYTES)).isEqualTo(BIG.length);
            softly.assertAll();
        }
    }
}
