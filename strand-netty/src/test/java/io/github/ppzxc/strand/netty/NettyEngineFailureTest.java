package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyEngineFailureTest {
    private @Nullable NettyEngineRig rig;

    @AfterEach
    void tearDown() throws IOException {
        if (rig != null) {
            rig.close();
        }
    }

    @Test
    void anUnexpectedErrorFromTheChannelEndsTheConnectionAndKeepsTheCauseAsTheClosedResult() throws Exception {
        rig = NettyEngineRig.client();
        final UnsupportedOperationException boom = new UnsupportedOperationException("쓰기를 지원하지 않는 채널");
        rig.channel.failWritesUnexpectedly(boom);

        final RequestHandle pending = rig.connection.request(Request.of(NettyEngineRig.TYPE, new byte[20]));

        final CloseNotice notice = rig.fixture.result(rig.connection.closed());
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(notice.cause()).containsSame(boom);
        assertThat(rig.fixture.result(pending.result()).status()).isEqualTo(Status.UNAVAILABLE);
        NettyRig.awaitTrue(() -> rig.owner.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        assertThat(rig.owner.usage(Resource.PREPARING_CONNECTIONS).current()).isZero();
    }
}
