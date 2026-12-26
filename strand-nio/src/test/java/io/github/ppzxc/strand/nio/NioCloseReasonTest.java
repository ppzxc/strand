package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import io.github.ppzxc.strand.nio.internal.NioTestMessages;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketAddress;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class NioCloseReasonTest extends NioTestFixture {
    private static final String REASON = "점검을 시작한다";

    private static void send(final Socket socket, final Endpoint peer) throws IOException {
        for (final OutboundMessage message : NioTestMessages.takeOutputs(peer)) {
            socket.getOutputStream().write(message.bytes());
        }
    }

    private static void closeWithReason(final SocketAddress address, final int errorCode, final String reason)
            throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(address);
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            final Endpoint peer = Endpoint.client(EndpointConfig.defaults());
            final byte[] buffer = new byte[4096];
            boolean authenticated = false;
            while (!authenticated) {
                send(socket, peer);
                NioTestMessages.deliver(peer, buffer, socket.getInputStream().read(buffer));
                authenticated = NioTestMessages.drainEvents(peer).stream()
                        .anyMatch(event -> event.kind() == Event.Kind.AUTHENTICATED);
            }
            peer.close(errorCode, reason);
            send(socket, peer);
            int count = 0;
            while (count >= 0) {
                count = socket.getInputStream().read(buffer);
            }
        }
    }

    @Test
    void theReasonOfThePeersCloseReachesTheCloseNotice()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
            final Listener listener = listen(acceptingServer(fixture)
                    .handlerFactory(connection -> {
                        accepted.complete(connection);
                        return PreparedHandler.of(request -> {});
                    })
                    .build());

            closeWithReason(listener.localAddress(), ErrorCode.INTERNAL_ERROR, REASON);

            final CloseNotice notice =
                    fixture.result(AppFixtureSupport.get(accepted).closed());
            softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
            softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
            softly.assertThat(notice.reason()).contains(REASON);
        }
        softly.assertAll();
    }

    @Test
    void theReasonOfACloseDuringPreparationReachesTheConnectionFailure()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
            final CompletableFuture<PreparedHandler> neverPrepared = new CompletableFuture<>();
            final Listener listener = listen(acceptingServer(fixture)
                    .handlerFactory(connection -> neverPrepared.get())
                    .onConnectionFailure(failures::add)
                    .build());

            closeWithReason(listener.localAddress(), ErrorCode.INTERNAL_ERROR, REASON);

            final PreparationFailure failure = failures.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
            neverPrepared.cancel(false);
            softly.assertThat(failure).isNotNull();
            softly.assertThat(failure.cause())
                    .isInstanceOfSatisfying(
                            ConnectionEndedException.class,
                            ended -> softly.assertThat(ended.notice().reason()).contains(REASON));
        }
        softly.assertAll();
    }

    @Test
    void aCloseWithoutAReasonHasNone() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
            final Listener listener = listen(acceptingServer(fixture)
                    .handlerFactory(connection -> {
                        accepted.complete(connection);
                        return PreparedHandler.of(request -> {});
                    })
                    .build());

            final NioStrandConnection connection = AppFixtureSupport.get(
                    fixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));
            final NioStrandConnection peer = AppFixtureSupport.get(accepted);
            connection.close();

            final CloseNotice byPeer = fixture.result(peer.closed());
            softly.assertThat(byPeer.sender()).contains(CloseNotice.Sender.PEER);
            softly.assertThat(byPeer.reason()).isEmpty();
            softly.assertThat(fixture.result(connection.closed()).reason()).isEmpty();
        }
        softly.assertAll();
    }
}
