package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.params.provider.Arguments;

final class NettyStrandIncomingEndSupport {

    static final int FIRST_COUNT = 1;

    private NettyStrandIncomingEndSupport() {}

    static PeerLink rawClient(final AppFixture fixture, final RequestHandler handler)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(handler)
                .build();
        final Listener listener = AppFixture.get(server.listen(AppSupport.anyLoopback()));
        return new PeerLink(
                Endpoint.client(EndpointConfig.defaults().maxConcurrentStreams(8)),
                new Socket(InetAddress.getLoopbackAddress(), ((InetSocketAddress) listener.localAddress()).getPort()));
    }

    static void requireFirstHandler(final AtomicInteger started) {
        if (started.incrementAndGet() != FIRST_COUNT) {
            throw new AssertionError("handler started more than once");
        }
    }

    static IncomingRequest takeReceived(final BlockingQueue<IncomingRequest> received) throws InterruptedException {
        final IncomingRequest request = received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).as("핸들러가 요청을 받았다").isNotNull();
        return request;
    }

    static AcceptanceKind kindOf(final Result<ResponseAcceptance> result)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRigSupport.awaitTrue(result::isDone);
        return result.resultNow().kind();
    }

    static void sendReset(final PeerLink peer, final long streamId, final long errorCode) throws IOException {
        final ByteBuffer frame = ByteBuffer.allocate(24);
        frame.putInt(20).putShort((short) 4).put((byte) 0).put((byte) 0).putLong(streamId);
        frame.putShort((short) 0).putShort((short) 0).putInt((int) errorCode);
        peer.writeRaw(frame.array());
    }

    static Stream<Arguments> transports() {
        return Stream.of(
                Arguments.of("tcp", (Supplier<AppFixture>) AppFixture::plain),
                Arguments.of("tls", (Supplier<AppFixture>) AppFixture::tls));
    }
}
