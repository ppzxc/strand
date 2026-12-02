package io.github.ppzxc.strand.integration;

import static io.github.ppzxc.strand.integration.Fixtures.APPLICATION_TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.RequestResult;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DisplayName;

@NullMarked
@SuppressWarnings("PMD.TestClassWithoutTestCases")
@PolicyException(
        rule = "PMD.TestClassWithoutTestCases",
        reason = "@TransportTest is a JUnit @ParameterizedTest composed annotation that PMD does not recognize.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class AuthIntegrationTest {

    private static final int HEADER_BYTES = 20;
    private static final int PREFACE_BYTES = 8;
    private static final int HELLO = 1;
    private static final int AUTH = 5;
    private static final int ACK = 1;

    private static final int SILENCE_MS = 300;

    private static final byte[] PREFACE = {(byte) 0xc0, (byte) 0xde, 0x53, 0x54, 0x52, 0x30, 0, 0};

    @TransportTest
    @DisplayName("클라이언트의 요청은 AUTH(ACK)를 받은 뒤에야 서버에 도달한다 (규격 3.3)")
    void clientRequestReachesTheServerOnlyAfterAuthAck(final Transport transport) throws IOException {
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final CompletableFuture<WirePeer> connecting =
                    WirePeer.connectLater(transport, listener.getLocalPort(), null);
            try (Socket raw = listener.accept();
                    DataInputStream input = new DataInputStream(raw.getInputStream());
                    OutputStream out = raw.getOutputStream()) {
                assertThat(readBytes(input, PREFACE_BYTES)).isEqualTo(PREFACE);
                assertThat(typeOf(readFrame(input))).isEqualTo(HELLO);
                out.write(frame(HELLO, 0, new byte[0]));
                out.write(frame(HELLO, ACK, new byte[0]));
                final byte[] helloAck = readFrame(input);
                final byte[] auth = readFrame(input);
                assertThat(typeOf(helloAck)).isEqualTo(HELLO);
                assertThat(flagsOf(helloAck)).isEqualTo(ACK);
                assertThat(typeOf(auth)).isEqualTo(AUTH);
                assertThat(new String(auth, HEADER_BYTES + 1, 9, StandardCharsets.US_ASCII))
                        .isEqualTo("ANONYMOUS");

                raw.setSoTimeout(SILENCE_MS);
                assertThatThrownBy(input::readByte).isInstanceOf(SocketTimeoutException.class);
                assertThat(connecting).isNotDone();

                out.write(frame(AUTH, ACK, new byte[0]));
                try (WirePeer client = Fixtures.await(connecting)) {
                    client.request(APPLICATION_TYPE, Fixtures.payload("hello"));
                    raw.setSoTimeout((int) Fixtures.TIMEOUT_MS);
                    final byte[] request = readFrame(input);
                    assertThat(typeOf(request)).isEqualTo(APPLICATION_TYPE);
                    assertThat(ByteBuffer.wrap(request, 8, 8).getLong()).isEqualTo(1L);
                    assertThat(client.authenticated()).isEmpty();
                }
            }
        }
    }

    @TransportTest
    @DisplayName("서버가 먼저 내는 요청은 AUTH를 통과시킨 뒤에야 클라이언트에 도달한다 (규격 3.3)")
    void serverInitiatedRequestReachesTheClientOnlyAfterAuth(final Transport transport)
            throws IOException, InterruptedException {
        try (TcpServer server = TcpServer.start(transport);
                Socket raw = new Socket(InetAddress.getLoopbackAddress(), server.port());
                DataInputStream input = new DataInputStream(raw.getInputStream());
                OutputStream out = raw.getOutputStream()) {
            out.write(PREFACE);
            out.write(frame(HELLO, 0, new byte[0]));

            final byte[] serverHello = readFrame(input);
            final byte[] helloAck = readFrame(input);
            assertThat(typeOf(serverHello)).isEqualTo(HELLO);
            assertThat(typeOf(helloAck)).isEqualTo(HELLO);
            assertThat(flagsOf(helloAck)).isEqualTo(ACK);
            out.write(frame(HELLO, ACK, new byte[0]));

            raw.setSoTimeout(SILENCE_MS);
            assertThatThrownBy(input::readByte).isInstanceOf(SocketTimeoutException.class);
            assertThat(server.pollPeer()).isNull();

            out.write(frame(AUTH, 0, anonymousAuthPayload()));
            final WirePeer serverSide = server.awaitPeer();
            serverSide.request(APPLICATION_TYPE, Fixtures.payload("from-server"));
            raw.setSoTimeout((int) Fixtures.TIMEOUT_MS);
            final byte[] authAck = readFrame(input);
            final byte[] request = readFrame(input);
            assertThat(typeOf(authAck)).isEqualTo(AUTH);
            assertThat(flagsOf(authAck)).isEqualTo(ACK);
            assertThat(typeOf(request)).isEqualTo(APPLICATION_TYPE);
            assertThat(ByteBuffer.wrap(request, 8, 8).getLong()).isEqualTo(2L);
            assertThat(WirePeerEvents.observe(serverSide).closedNotices()).isEmpty();
        }
    }

    @TransportTest
    @DisplayName("ANONYMOUS로 수립한 연결에서 클라이언트가 AUTH 통과를 알게 되고 요청이 오간다 (규격 3.3.1)")
    void anonymousEstablishmentCompletesBetweenRealEndpoints(final Transport transport) {
        try (TcpServer server = TcpServer.start(transport, type -> Fixtures.STATUS_OK);
                WirePeer client = WirePeer.connect(transport, server.port(), null)) {
            assertThat(client.authenticated()).isEmpty();

            final RequestResult result = Fixtures.await(
                    client.request(APPLICATION_TYPE, Fixtures.payload("hello")).result());

            assertThat(result.status()).isEqualTo(Fixtures.STATUS_OK);
        }
    }

    private static byte[] anonymousAuthPayload() {
        final byte[] name = "ANONYMOUS".getBytes(StandardCharsets.US_ASCII);
        final byte[] payload = new byte[1 + name.length];
        payload[0] = (byte) name.length;
        System.arraycopy(name, 0, payload, 1, name.length);
        return payload;
    }

    private static byte[] frame(final int type, final int flags, final byte[] payload) {
        final ByteBuffer buffer = ByteBuffer.allocate(HEADER_BYTES + payload.length);
        buffer.putInt(HEADER_BYTES - 4 + payload.length);
        buffer.putShort((short) type);
        buffer.put((byte) flags);
        buffer.put((byte) 0);
        buffer.putLong(0L);
        buffer.putShort((short) 0);
        buffer.putShort((short) 0);
        buffer.put(payload);
        return buffer.array();
    }

    private static int typeOf(final byte[] frame) {
        return ((frame[4] & 0xFF) << 8) | (frame[5] & 0xFF);
    }

    private static int flagsOf(final byte[] frame) {
        return frame[6] & 0xFF;
    }

    private static byte[] readBytes(final DataInputStream input, final int count) throws IOException {
        final byte[] bytes = new byte[count];
        input.readFully(bytes);
        return bytes;
    }

    private static byte[] readFrame(final DataInputStream input) throws IOException {
        final byte[] length = readBytes(input, 4);
        final byte[] rest = readBytes(input, ByteBuffer.wrap(length).getInt());
        final byte[] frame = new byte[4 + rest.length];
        System.arraycopy(length, 0, frame, 0, 4);
        System.arraycopy(rest, 0, frame, 4, rest.length);
        return frame;
    }
}
