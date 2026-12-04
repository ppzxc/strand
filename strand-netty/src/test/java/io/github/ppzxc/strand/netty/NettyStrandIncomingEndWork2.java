package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.provider.Arguments;

@NullMarked
class NettyStrandIncomingEndWork2 extends NettyStrandIncomingEndWork {
    @AfterEach
    void cleanUp() {
        if (peer != null) {
            peer.close();
        }
        if (fixture != null) {
            fixture.close();
        }
    }

    void startServerWithRawClient(final RequestHandler handler)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        fixture = AppFixture.plain();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(handler)
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        peer = new PeerLink(
                Endpoint.client(EndpointConfig.defaults().maxConcurrentStreams(8)),
                new Socket(InetAddress.getLoopbackAddress(), ((InetSocketAddress) listener.localAddress()).getPort()));
        peer.run(endpoint -> {});
        NettyRig.awaitTrue(() -> peer.events().stream().anyMatch(e -> e.kind() == Event.Kind.AUTHENTICATED));
    }

    IncomingRequest takeReceived() throws InterruptedException {
        final IncomingRequest request = received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).as("핸들러가 요청을 받았다").isNotNull();
        return request;
    }

    static AcceptanceKind kindOf(final Result<ResponseAcceptance> result)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRig.awaitTrue(result::isDone);
        return result.resultNow().kind();
    }

    void sendReset(final long streamId, final long errorCode) throws IOException {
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
