package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLException;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyLastWordsTest {
    private static final byte[] FORGED_RECORD = Arrays.copyOf(new byte[] {23, 3, 3, 0, 32}, 37);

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

    @Test
    void aResponseReadWithATlsCloseEndsTheConnectionAtOnce()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final CloseNotice notice =
                noticeAfterResponse(AppFixture.tls(), new LastWordsPeer(true, 0, LastWordsWire::endTls));

        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
    }

    @Test
    void aResponseReadWithAnInvalidTlsRecordSurvives()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final CloseNotice notice =
                noticeAfterResponse(AppFixture.tls(), new LastWordsPeer(true, 0, wire -> wire.writeRaw(FORGED_RECORD)));

        assertThat(notice.cause()).containsInstanceOf(SSLException.class);
    }

    @Test
    void aResponseReadWithATlsCloseSurvivesABlockedOutput()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final CloseNotice notice = noticeAfterResponse(
                AppFixture.tls(), new LastWordsPeer(true, LastWordsPeer.OVER_OUTPUT_SLOTS, LastWordsWire::endTls), 0);

        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
    }

    private CloseNotice noticeAfterResponse(final AppFixture fixture, final LastWordsPeer peer)
            throws InterruptedException, ExecutionException, TimeoutException {
        return noticeAfterResponse(fixture, peer, Long.MAX_VALUE);
    }

    private CloseNotice noticeAfterResponse(
            final AppFixture fixture, final LastWordsPeer peer, final long writableBytes)
            throws InterruptedException, ExecutionException, TimeoutException {
        closeables.track(fixture);
        closeables.track(peer);
        final StubChannel channel = new StubChannel();
        final NettyStrandClient client = fixture.clientBuilder()
                .channels(() -> channel)
                .idlePingInterval(Duration.ofMinutes(1))
                .ackTimeout(Duration.ofSeconds(30))
                .preparationDeadline(Duration.ofMinutes(1))
                .build();
        final NettyStrandConnection connection =
                AppFixture.get(client.connect(peer.address(), Transport.webSocket("/s")));
        closeables.track(connection::abort);
        final RequestHandle handle = connection.request(Request.of(AppFixture.TYPE, new byte[1]));
        peer.awaitRequest();
        channel.capacity(writableBytes);
        peer.speak();

        assertThat(fixture.result(handle.result()).status()).isEqualTo(Status.OK);
        return fixture.result(connection.closed());
    }
}
