package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.netty.internal.MessageWire;
import io.github.ppzxc.strand.netty.internal.WebSocketWire;
import io.github.ppzxc.strand.netty.internal.WireMessage;
import io.github.ppzxc.strand.netty.internal.WireUpgradeException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class WebSocketWireTest {
    private static final String UPGRADE_HEADERS = "Upgrade: websocket\r\nConnection: Upgrade\r\n"
            + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Protocol: strand\r\n";

    private static final int MAX = 1024;
    private final byte[] binarySource = {1, 2, 3};
    private final WireMessage binaryMessage = WireMessage.binary(binarySource);

    private static byte[] clientFrame(final int opcode, final boolean fin, final byte[] payload) {
        return RawWebSocket.encode(opcode, fin, payload, true);
    }

    private static RawWebSocket.Frame onlyFrame(final byte[] wire) throws IOException {
        assertThat(wire).as("expected websocket wire output").isNotEmpty();
        return RawWebSocket.read(new ByteArrayInputStream(wire));
    }

    @Test
    void aBinaryMessageOwnsItsPayloadAndReturnsCopies() {
        binarySource[0] = 9;
        binaryMessage.bytes()[1] = 8;

        assertThat(binaryMessage.bytes()).containsExactly(1, 2, 3);
    }

    @Test
    void aBinaryMessageBecomesAMessageAndOneIsSentAsOneFrame() throws IOException {
        final SoftAssertions softly = new SoftAssertions();

        final WebSocketWire wire = WebSocketWire.established(false, MAX);

        wire.feed(clientFrame(RawWebSocket.BINARY, true, new byte[] {1, 2, 3}));
        final WireMessage message = wire.pollMessage();
        wire.sendMessage(new byte[] {9});

        softly.assertThat(message.kind()).isEqualTo(WireMessage.Kind.BINARY);
        softly.assertThat(message.bytes()).containsExactly(1, 2, 3);
        softly.assertThat(message.toString()).contains("BINARY");
        softly.assertThat(wire.wirePending()).isTrue();
        final RawWebSocket.Frame frame = onlyFrame(wire.pollWire());
        softly.assertThat(frame.opcode).isEqualTo(RawWebSocket.BINARY);
        softly.assertThat(frame.fin).isTrue();
        softly.assertThat(frame.payload).containsExactly(9);
        softly.assertThat(wire.pollWire()).isEmpty();
        softly.assertThat(wire.hasMessages()).isFalse();
        wire.release();
        wire.release();
        softly.assertAll();
    }

    @Test
    void aTextMessageAndAnOversizedFrameAreUnsupportedInput() throws IOException {
        final SoftAssertions softly = new SoftAssertions();

        final WebSocketWire text = WebSocketWire.established(false, MAX);
        text.feed(clientFrame(RawWebSocket.TEXT, true, new byte[] {'a'}));
        final WebSocketWire oversized = WebSocketWire.established(false, MAX);
        oversized.feed(RawWebSocket.headerClaiming(RawWebSocket.BINARY, true, MAX + 1, true));
        final WebSocketWire unmasked = WebSocketWire.established(false, MAX);
        unmasked.feed(RawWebSocket.encode(RawWebSocket.BINARY, true, new byte[] {1}, false));

        softly.assertThat(text.pollMessage().kind()).isEqualTo(WireMessage.Kind.UNSUPPORTED);
        softly.assertThat(oversized.pollMessage().kind()).isEqualTo(WireMessage.Kind.UNSUPPORTED);
        softly.assertThat(unmasked.pollMessage().kind()).isEqualTo(WireMessage.Kind.UNSUPPORTED);
        text.feed(clientFrame(RawWebSocket.BINARY, true, new byte[] {1}));
        softly.assertThat(text.pollMessage()).isNull();
        softly.assertThat(WireMessage.unsupported().toString()).isEqualTo("UNSUPPORTED");
        softly.assertAll();
    }

    @Test
    void aPingIsAnsweredWithAPongAndNeverReachesTheEngine() throws IOException {
        final SoftAssertions softly = new SoftAssertions();

        final WebSocketWire wire = WebSocketWire.established(false, MAX);

        wire.feed(clientFrame(RawWebSocket.PING, true, new byte[] {5}));
        wire.feed(clientFrame(RawWebSocket.PONG, true, new byte[0]));

        softly.assertThat(wire.pollMessage()).isNull();
        final RawWebSocket.Frame pong = onlyFrame(wire.pollWire());
        softly.assertThat(pong.opcode).isEqualTo(RawWebSocket.PONG);
        softly.assertThat(pong.payload).containsExactly(5);
        softly.assertAll();
    }

    @Test
    void aPeerCloseIsEchoedWithItsCodeAndReportedOnce() throws IOException {
        final SoftAssertions softly = new SoftAssertions();

        final WebSocketWire wire = WebSocketWire.established(false, MAX);

        wire.feed(clientFrame(RawWebSocket.CLOSE, true, RawWebSocket.closePayload(1001)));

        softly.assertThat(wire.pollMessage().kind()).isEqualTo(WireMessage.Kind.PEER_CLOSED);
        final RawWebSocket.Frame echo = onlyFrame(wire.pollWire());
        softly.assertThat(echo.closeStatus()).isEqualTo(1001);
        softly.assertThat(echo.closeReason()).isEmpty();
        softly.assertThat(wire.closeSent()).isTrue();
        wire.sendClose(1000);
        softly.assertThat(wire.pollWire()).isEmpty();
        softly.assertThatThrownBy(() -> wire.sendMessage(new byte[] {1})).isInstanceOf(IOException.class);
        final WireMessage ignored = WireMessage.peerClosed();
        softly.assertThat(ignored.kind()).isEqualTo(WireMessage.Kind.PEER_CLOSED);
        softly.assertAll();
    }

    @Test
    void aCloseWithoutAStatusIsEchoedWithoutOne() throws IOException {
        final WebSocketWire wire = WebSocketWire.established(false, MAX);

        wire.feed(clientFrame(RawWebSocket.CLOSE, true, new byte[0]));

        assertThat(onlyFrame(wire.pollWire()).closeStatus()).isEqualTo(-1);
    }

    @Test
    void closeCanBeSentOnceAndNotBeforeTheUpgrade() throws IOException {
        final SoftAssertions softly = new SoftAssertions();

        final WebSocketWire wire = WebSocketWire.established(true, MAX);

        wire.sendClose(1000);
        wire.sendClose(1011);

        final RawWebSocket.Frame close = onlyFrame(wire.pollWire());
        softly.assertThat(close.closeStatus()).isEqualTo(1000);
        softly.assertThat(wire.pollWire()).isEmpty();

        final WebSocketWire serverBefore = WebSocketWire.server("/s", MAX);
        serverBefore.sendClose(1000);
        softly.assertThat(serverBefore.closeSent()).isFalse();
        softly.assertThat(serverBefore.established()).isFalse();
        softly.assertThatThrownBy(() -> serverBefore.sendMessage(new byte[1])).isInstanceOf(IOException.class);
        serverBefore.start();
        serverBefore.release();
        serverBefore.feed(new byte[] {1});
        softly.assertAll();
    }

    private static String upgrade(final String path, final String headers) {
        return "GET " + path + " HTTP/1.1\r\nHost: h\r\n" + headers + "\r\n";
    }

    private static byte[] ascii(final String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    @Test
    void aServerRejectsAnUnsupportedWebSocketVersionWith426() {
        final MessageWire wire = WebSocketWire.server("/s", MAX);

        assertThatThrownBy(() -> wire.feed(ascii(upgrade("/s", UPGRADE_HEADERS + "Sec-WebSocket-Version: 9\r\n"))))
                .isInstanceOfSatisfying(
                        WireUpgradeException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(426));
    }

    @Test
    void aServerRejectsGarbageAndAMissingVersionWith400() {
        final SoftAssertions softly = new SoftAssertions();

        final MessageWire garbage = WebSocketWire.server("/s", MAX);
        final MessageWire noVersion = WebSocketWire.server("/s", MAX);

        softly.assertThatThrownBy(() -> garbage.feed(ascii("XYZ\r\n\r\n"))).isInstanceOf(WireUpgradeException.class);
        softly.assertThatThrownBy(() -> noVersion.feed(ascii(upgrade("/s", UPGRADE_HEADERS))))
                .isInstanceOf(WireUpgradeException.class);
        softly.assertAll();
    }

    @Test
    void aServerRejectsAPost() {
        final MessageWire post = WebSocketWire.server("/s", MAX);

        assertThatThrownBy(() -> post.feed(ascii("POST /s HTTP/1.1\r\nHost: h\r\n" + UPGRADE_HEADERS + "\r\n")))
                .isInstanceOfSatisfying(
                        WireUpgradeException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(404));
    }

    @Test
    void aClientRejectsANon101ResponseAndGarbage() throws IOException {
        final SoftAssertions softly = new SoftAssertions();

        final MessageWire refused = WebSocketWire.client(URI.create("ws://h:1/s"), MAX);
        refused.start();
        softly.assertThat(refused.pollWire()).isNotEmpty();
        final MessageWire garbage = WebSocketWire.client(URI.create("ws://h:1/s"), MAX);
        garbage.start();

        softly.assertThatThrownBy(() -> refused.feed(ascii("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n")))
                .isInstanceOfSatisfying(
                        WireUpgradeException.class,
                        e -> softly.assertThat(e.httpStatus()).isEqualTo(404));
        softly.assertThatThrownBy(() -> garbage.feed(ascii("XYZ\r\n\r\n"))).isInstanceOf(WireUpgradeException.class);
        softly.assertAll();
    }

    @Test
    void aClientWithoutAnUpgradeRequestIsNotEstablishedAndSendsNothing() {
        final SoftAssertions softly = new SoftAssertions();

        final MessageWire server = WebSocketWire.server("/s", MAX);

        softly.assertThat(server.established()).isFalse();
        softly.assertThat(server.wirePending()).isFalse();
        softly.assertThat(server.pollWire()).isEmpty();
        softly.assertThat(server.pollMessage()).isNull();
        softly.assertAll();
    }
}
