package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyEngineFailureTest {
    @Test
    void anUnexpectedErrorFromTheChannelEndsTheConnectionAndKeepsTheCauseAsTheClosedResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyEngineRig engine = NettyEngineRig.client()) {
            final UnsupportedOperationException boom = new UnsupportedOperationException("쓰기를 지원하지 않는 채널");
            engine.failWritesUnexpectedly(boom);

            final RequestHandle pending = engine.request(Request.of(NettyEngineRig.TYPE, new byte[20]));

            final CloseNotice notice = engine.closeNotice();
            final int pendingStatus = engine.result(pending.result()).status();
            assertSoftly(softly -> {
                softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
                softly.assertThat(notice.cause()).containsSame(boom);
                softly.assertThat(pendingStatus).isEqualTo(Status.UNAVAILABLE);
                softly.assertThat(engine.ownerUsage(Resource.PREPARING_CONNECTIONS))
                        .isZero();
            });
            NettyRig.awaitTrue(() -> engine.ownerUsage(Resource.TOTAL_CONNECTIONS) == 0);
        }
    }
}
