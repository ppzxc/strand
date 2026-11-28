package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.OptionalLong;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class NettyStrandIncomingEndTest {
    private static final int FIRST_COUNT = 1;

    private @Nullable AppFixture fixture;
    private @Nullable PeerLink peer;
    private final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();

    @AfterEach
    void cleanUp() {
        if (peer != null) {
            peer.close();
        }
        if (fixture != null) {
            fixture.close();
        }
    }

    private void startServerWithRawClient(final RequestHandler handler) throws Exception {
        fixture = AppFixture.plain();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(handler)
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        final Socket socket =
                new Socket(InetAddress.getLoopbackAddress(), ((InetSocketAddress) listener.localAddress()).getPort());
        peer = new PeerLink(Endpoint.client(EndpointConfig.defaults().maxConcurrentStreams(8)), socket);
        peer.run(endpoint -> {});
        NettyRig.awaitTrue(() -> peer.events().stream().anyMatch(e -> e.kind() == Event.Kind.AUTHENTICATED));
    }

    private IncomingRequest takeReceived() throws InterruptedException {
        final IncomingRequest request = received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).as("핸들러가 요청을 받았다").isNotNull();
        return request;
    }

    private static AcceptanceKind kindOf(final Result<ResponseAcceptance> result) throws Exception {
        NettyRig.awaitTrue(result::isDone);
        return result.resultNow().kind();
    }

    private void sendReset(final long streamId, final long errorCode) throws IOException {
        final ByteBuffer frame = ByteBuffer.allocate(24);
        frame.putInt(20).putShort((short) 4).put((byte) 0).put((byte) 0).putLong(streamId);
        frame.putShort((short) 0).putShort((short) 0).putInt((int) errorCode);
        peer.writeRaw(frame.array());
    }

    static Stream<String> transports() {
        return Stream.of("tcp", "tls");
    }

    @ParameterizedTest
    @MethodSource("transports")
    void aPeerCancelEndsTheReceivedRequestAsPeerResetAndReturnsItsReservations(final String transport)
            throws Exception {
        fixture = transport.equals("tls") ? AppFixture.tls() : AppFixture.plain();
        final CompletableFuture<IncomingRequest> received = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(received::complete)
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle handle = connection.request(Request.of(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = AppFixture.get(received);

        handle.cancel();
        final RequestEnd end = fixture.result(request.ended());

        assertThat(end.isPeerReset()).isTrue();
        assertThat(end.errorCode()).isEqualTo(OptionalLong.of(4));
        assertThat(request.connection()
                        .resourceUsage(Resource.INCOMING_REQUESTS)
                        .current())
                .isZero();
        connection.abort();
        listener.close();
    }

    @Test
    void aPeerResetEndsTheReceivedRequestAsPeerResetWithItsErrorCode() throws Exception {
        startServerWithRawClient(received::add);
        peer.run(endpoint -> endpoint.request(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = takeReceived();

        sendReset(1, 0x1234);
        final RequestEnd end = fixture.result(request.ended());

        assertThat(end.isPeerReset()).isTrue();
        assertThat(end.isResponseAccepted()).isFalse();
        assertThat(end.isConnectionEnd()).isFalse();
        assertThat(end.errorCode()).isEqualTo(OptionalLong.of(0x1234));
        NettyRig.awaitTrue(() -> request.connection()
                                .resourceUsage(Resource.INCOMING_REQUESTS)
                                .current()
                        == 0
                && request.connection().resourceUsage(Resource.INCOMING_BYTES).current() == 0);
        assertThat(request.connection().resourceUsage(Resource.INCOMING_BYTES).current())
                .isZero();
    }

    @Test
    void respondingToARequestThePeerResetReportsRequestEndedAndLeavesTheEndAsPeerReset() throws Exception {
        startServerWithRawClient(received::add);
        peer.run(endpoint -> endpoint.request(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = takeReceived();
        sendReset(1, 4);
        fixture.result(request.ended());

        assertThat(kindOf(request.respond(Status.OK, new byte[0]))).isEqualTo(AcceptanceKind.REQUEST_ENDED);
        assertThat(request.ended().resultNow().isPeerReset()).isTrue();
    }

    @Test
    void anAcceptedResponseEndsTheRequestAsResponseAcceptedAndALaterResetChangesNothing() throws Exception {
        startServerWithRawClient(received::add);
        peer.run(endpoint -> endpoint.request(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = takeReceived();

        assertThat(kindOf(request.respond(Status.OK, new byte[] {2}))).isEqualTo(AcceptanceKind.ACCEPTED);
        final RequestEnd end = fixture.result(request.ended());
        sendReset(1, 4);
        assertThat(kindOf(request.respond(Status.OK, new byte[0]))).isEqualTo(AcceptanceKind.ALREADY_RESPONDED);

        assertThat(end.isResponseAccepted()).isTrue();
        assertThat(end.errorCode()).isEmpty();
        assertThat(request.ended().resultNow().isResponseAccepted()).isTrue();
    }

    @Test
    void aConnectionEndEndsTheRequestAsConnectionEndAndIsPreservedBeforeTheClosedResult() throws Exception {
        startServerWithRawClient(received::add);
        peer.run(endpoint -> endpoint.request(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = takeReceived();

        peer.disconnect();
        fixture.result(request.connection().closed());

        assertThat(request.ended().isDone()).isTrue();
        assertThat(request.ended().resultNow().isConnectionEnd()).isTrue();
        assertThat(request.ended().resultNow().errorCode()).isEmpty();
        assertThat(kindOf(request.respond(Status.OK, new byte[0]))).isEqualTo(AcceptanceKind.REQUEST_ENDED);
    }

    @Test
    void aRequestThatEndedWhileWaitingForTheHandlerExecutorNeverStartsItsHandler() throws Exception {
        final CountDownLatch firstStarted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger started = new AtomicInteger();
        startServerWithRawClient(request -> {
            received.add(request);
            if (started.incrementAndGet() != FIRST_COUNT) {
                throw new AssertionError("handler started more than once");
            }
            firstStarted.countDown();
            if (!release.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("handler was not released in time");
            }
        });
        final long[] second = new long[1];
        peer.run(endpoint -> {
            endpoint.request(AppFixture.TYPE, new byte[] {1});
            second[0] = endpoint.request(AppFixture.TYPE, new byte[] {2});
        });
        assertThat(firstStarted.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
        final IncomingRequest first = takeReceived();
        NettyRig.awaitTrue(
                () -> first.connection().resourceUsage(Resource.HANDLER_TASKS).current() == 2);

        peer.run(endpoint -> endpoint.cancelRequest(second[0]));
        NettyRig.awaitTrue(() ->
                first.connection().resourceUsage(Resource.INCOMING_REQUESTS).current() == 1);
        release.countDown();

        NettyRig.awaitTrue(
                () -> first.connection().resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        assertThat(started.get()).isEqualTo(1);
        assertThat(first.connection().resourceUsage(Resource.INCOMING_REQUESTS).current())
                .isEqualTo(1);
    }
}
