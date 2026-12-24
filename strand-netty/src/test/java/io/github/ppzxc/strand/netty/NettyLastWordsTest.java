package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyLastWordsTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void aResponseReadWithAWebSocketCloseSurvivesFullOutputSlots()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final CloseNotice notice = noticeAfterResponse(
                AppFixture.plain(),
                new LastWordsPeer(
                        false,
                        LastWordsPeer.OVER_OUTPUT_SLOTS,
                        wire -> wire.write(RawWebSocket.encode(
                                RawWebSocket.CLOSE, true, RawWebSocket.closePayload(1000), false))));

        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
    }

    @Test
    void aResponseReadWithAnInvalidWebSocketFrameSurvives()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final CloseNotice notice = noticeAfterResponse(
                AppFixture.plain(),
                new LastWordsPeer(
                        false,
                        0,
                        wire -> wire.write(RawWebSocket.encode(RawWebSocket.BINARY, true, new byte[1], true))));

        assertThat(notice.errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    private CloseNotice noticeAfterResponse(final AppFixture fixture, final LastWordsPeer peer)
            throws InterruptedException, ExecutionException, TimeoutException {
        closeables.track(fixture);
        closeables.track(peer);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(peer.address(), Transport.webSocket("/s")));
        closeables.track(connection::abort);
        final RequestHandle handle = connection.request(Request.of(AppFixture.TYPE, new byte[1]));
        peer.speak();

        assertThat(fixture.result(handle.result()).status()).isEqualTo(Status.OK);
        return fixture.result(connection.closed());
    }
}
