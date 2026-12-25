package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyCloseReasonTest {
    private static final int CLOSE_TYPE = 0x0003;

    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void theReasonOfAPeerCloseIsInTheNotice()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final CloseNotice ordinary = noticeAfterPeerClose(ErrorCode.NO_ERROR, "점검");
        final CloseNotice error = noticeAfterPeerClose(ErrorCode.EXCESSIVE_USE, "quota");

        softly.assertThat(ordinary.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(ordinary.reason()).contains("점검");
        softly.assertThat(error.errorCode()).isEqualTo(ErrorCode.EXCESSIVE_USE);
        softly.assertThat(error.reason()).contains("quota");
        softly.assertThat(noticeAfterPeerClose(ErrorCode.NO_ERROR, "").reason()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aCloseThatWasNotSentByThePeerHasNoReason() throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());

        final NettyStrandConnection closed = NettyResultsSupport.connect(closeables, fixture, request -> {});
        closed.close();
        final NettyStrandConnection aborted = NettyResultsSupport.connect(closeables, fixture, request -> {});
        aborted.abort();

        softly.assertThat(fixture.result(closed.closed()).reason()).isEmpty();
        softly.assertThat(fixture.result(aborted.closed()).reason()).isEmpty();
        softly.assertAll();
    }

    private CloseNotice noticeAfterPeerClose(final int errorCode, final String reason)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final Listener listener = AppSupport.listen(
                closeables,
                AppSupport.acceptingServer(fixture)
                        .handlerFactory(connection -> {
                            accepted.complete(connection);
                            return PreparedHandler.of(request -> {});
                        })
                        .build());
        final Socket socket = closeables.track(new Socket(
                InetAddress.getLoopbackAddress(), AppSupport.loopback(listener).getPort()));
        final PeerLink peer = closeables.track(new PeerLink(Endpoint.client(EndpointConfig.defaults()), socket));
        peer.run(endpoint -> {});
        NettyRigSupport.awaitTrue(
                () -> peer.events().stream().anyMatch(event -> event.kind() == Event.Kind.AUTHENTICATED));

        peer.writeRaw(closeFrame(errorCode, reason.getBytes(StandardCharsets.UTF_8)));

        return fixture.result(AppFixture.get(accepted).closed());
    }

    private static byte[] closeFrame(final int errorCode, final byte[] reason) {
        final int payload = Integer.BYTES + Long.BYTES + reason.length;
        return ByteBuffer.allocate(Endpoint.FRAME_HEADER_SIZE + payload)
                .putInt(Endpoint.FRAME_HEADER_SIZE - Integer.BYTES + payload)
                .putShort((short) CLOSE_TYPE)
                .putShort((short) 0)
                .putInt(0)
                .putLong(0)
                .putInt(errorCode)
                .putLong(0)
                .put(reason)
                .array();
    }
}
