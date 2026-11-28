package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import java.io.EOFException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyEngineTcpTest {
    private static final byte[] SMALL = new byte[10];

    private @Nullable NettyRealRig rig;

    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    private RequestHandle sendHeldRequest() throws Exception {
        final RequestHandle handle = rig.connection.request(Request.of(AppFixture.TYPE, SMALL));
        final IncomingRequest request = rig.received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).as("서버 핸들러가 요청을 받았다").isNotNull();
        return handle;
    }

    @Test
    void whenThePeerEndsTheConnectionPendingRequestsEndAndTheNoticeCarriesTheEndOfStream() throws Exception {
        rig = new NettyRealRig(false);
        final RequestHandle pending = sendHeldRequest();

        rig.relay.killConnections();

        final CloseNotice notice = rig.fixture.result(rig.connection.closed());
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(notice.cause()).get().isInstanceOf(EOFException.class);
        assertThat(rig.fixture.result(pending.result()).status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(pending.result().resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
    }

    @Test
    void whenThePeerResetsTheConnectionPendingRequestsEndAndTheNoticeCarriesTheIoError() throws Exception {
        rig = new NettyRealRig(false);
        final RequestHandle pending = sendHeldRequest();

        rig.relay.resetConnections();

        final CloseNotice notice = rig.fixture.result(rig.connection.closed());
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(notice.cause()).get().isNotInstanceOf(EOFException.class);
        assertThat(rig.fixture.result(pending.result()).status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(pending.result().resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
    }

    @Test
    void immediateCloseEndsEvenWhileAWriteIsBlockedByAPeerThatDoesNotRead() throws Exception {
        rig = new NettyRealRig(false);
        rig.relay.pause();
        final List<RequestHandle> handles = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            handles.add(rig.connection.request(Request.of(AppFixture.TYPE, new byte[60_000])));
        }
        rig.awaitStalls(1);

        rig.connection.abort();

        final CloseNotice notice = rig.fixture.result(rig.connection.closed());
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(notice.cause()).isEmpty();
        for (final RequestHandle handle : handles) {
            assertThat(rig.fixture.result(handle.result()).status()).isEqualTo(Status.UNAVAILABLE);
        }
    }
}
