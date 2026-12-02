package io.github.ppzxc.strand.integration.app;

import static io.github.ppzxc.strand.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import io.github.ppzxc.strand.nio.internal.NioTestMessages;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "The reserved-code fixture builds frames with NioTestMessages from nio.internal.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class ReservedCloseCodeTest {
    private static final int RESERVED_CODE = 99;

    private static final int ERROR_CODE_OFFSET = 20;

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    @Test
    void reservedErrorCodeInReceivedCloseReachesTheNoticeAsInternalError() throws IOException {
        final AppRig rig = closeables.track(new NioRig(false, new LimitSpec()));
        final AtomicReference<AppTypes.Connection> accepted = new AtomicReference<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().factory(connection -> {
            accepted.set(connection);
            return new AppTypes.Prepared(request -> {}, () -> {});
        }));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final Socket socket = closeables.track(
                new Socket(listener.address().getAddress(), listener.address().getPort()));
        socket.setSoTimeout(200);
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        handshake(client, socket);
        awaitTrue(() -> accepted.get() != null);

        client.close(ErrorCode.INTERNAL_ERROR);
        final byte[] close = NioTestMessages.takeOutputs(client).get(0).bytes();
        close[ERROR_CODE_OFFSET + 3] = RESERVED_CODE;
        socket.getOutputStream().write(close);
        socket.getOutputStream().flush();

        final CloseNotice notice = rig.result(accepted.get().closed());
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertThat(notice.errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        softly.assertAll();
    }

    private static void handshake(final Endpoint client, final Socket socket) throws IOException {
        final byte[] buffer = new byte[8192];
        for (int round = 0; round < 100; round++) {
            for (final OutboundMessage message : NioTestMessages.takeOutputs(client)) {
                socket.getOutputStream().write(message.bytes());
            }
            socket.getOutputStream().flush();
            try {
                final int read = socket.getInputStream().read(buffer);
                if (read < 0) {
                    throw new AssertionError("핸드셰이크 중 서버가 연결을 끊었다");
                }
                NioTestMessages.deliver(client, Arrays.copyOf(buffer, read));
            } catch (SocketTimeoutException idle) {
                assertThat(idle.bytesTransferred).isZero();
            }
            for (final Event event : NioTestMessages.drainEvents(client)) {
                if (event.kind() == Event.Kind.AUTHENTICATED) {
                    return;
                }
            }
        }
        throw new AssertionError("핸드셰이크가 끝나지 않았다");
    }
}
