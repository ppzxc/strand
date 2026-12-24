package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.netty.internal.MessageWire;
import io.github.ppzxc.strand.netty.internal.WebSocketWire;
import io.github.ppzxc.strand.netty.internal.WireMessage;
import io.github.ppzxc.strand.netty.internal.WireUpgradeException;
import java.io.IOException;
import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class WebSocketWireTest {
    final byte[] binarySource = {1, 2, 3};
    final WireMessage binaryMessage = WireMessage.binary(binarySource);

    @Test
    void aBinaryMessageOwnsItsPayloadAndReturnsCopies() {
        binarySource[0] = 9;
        binaryMessage.bytes()[1] = 8;

        assertThat(binaryMessage.bytes()).containsExactly(1, 2, 3);
    }

    @Test
    void aBinaryMessageBecomesAMessageAndOneIsSentAsOneFrame() throws IOException {
        final SoftAssertions softly = new SoftAssertions();

        final WebSocketWire wire = WebSocketWire.established(false, WebSocketWireSupport.MAX);

        wire.feed(WebSocketWireSupport.clientFrame(RawWebSocket.BINARY, true, new byte[] {1, 2, 3}));
        final WireMessage message = Objects.requireNonNull(wire.pollMessage());
        wire.sendMessage(new byte[] {9});

        softly.assertThat(message.kind()).isEqualTo(WireMessage.Kind.BINARY);
        softly.assertThat(message.bytes()).containsExactly(1, 2, 3);
        softly.assertThat(message.toString()).contains("BINARY");
        softly.assertThat(wire.wirePending()).isTrue();
        final RawWebSocket.Frame frame = WebSocketWireSupport.onlyFrame(wire.pollWire());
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

        final WebSocketWire text = WebSocketWire.established(false, WebSocketWireSupport.MAX);
        text.feed(WebSocketWireSupport.clientFrame(RawWebSocket.TEXT, true, new byte[] {'a'}));
        final WebSocketWire oversized = WebSocketWire.established(false, WebSocketWireSupport.MAX);
        oversized.feed(RawWebSocket.headerClaiming(RawWebSocket.BINARY, true, WebSocketWireSupport.MAX + 1, true));
        final WebSocketWire unmasked = WebSocketWire.established(false, WebSocketWireSupport.MAX);
        unmasked.feed(RawWebSocket.encode(RawWebSocket.BINARY, true, new byte[] {1}, false));

        softly.assertThat(Objects.requireNonNull(text.pollMessage()).kind()).isEqualTo(WireMessage.Kind.UNSUPPORTED);
        softly.assertThat(Objects.requireNonNull(oversized.pollMessage()).kind())
                .isEqualTo(WireMessage.Kind.UNSUPPORTED);
        softly.assertThat(Objects.requireNonNull(unmasked.pollMessage()).kind())
                .isEqualTo(WireMessage.Kind.UNSUPPORTED);
        text.feed(WebSocketWireSupport.clientFrame(RawWebSocket.BINARY, true, new byte[] {1}));
        softly.assertThat(text.pollMessage()).isNull();
        softly.assertThat(WireMessage.unsupported().toString()).isEqualTo("UNSUPPORTED");
        softly.assertAll();
    }

    @Test
    void aPingIsAnsweredWithAPongAndNeverReachesTheEngine() throws IOException {
        final SoftAssertions softly = new SoftAssertions();

        final WebSocketWire wire = WebSocketWire.established(false, WebSocketWireSupport.MAX);

        wire.feed(WebSocketWireSupport.clientFrame(RawWebSocket.PING, true, new byte[] {5}));
        wire.feed(WebSocketWireSupport.clientFrame(RawWebSocket.PONG, true, new byte[0]));

        softly.assertThat(wire.pollMessage()).isNull();
        final RawWebSocket.Frame pong = WebSocketWireSupport.onlyFrame(wire.pollWire());
        softly.assertThat(pong.opcode).isEqualTo(RawWebSocket.PONG);
        softly.assertThat(pong.payload).containsExactly(5);
        softly.assertAll();
    }

    @Test
    void aPeerCloseIsEchoedWithItsCodeAndReportedOnce() throws IOException {
        final SoftAssertions softly = new SoftAssertions();

        final WebSocketWire wire = WebSocketWire.established(false, WebSocketWireSupport.MAX);

        wire.feed(WebSocketWireSupport.clientFrame(RawWebSocket.CLOSE, true, RawWebSocket.closePayload(1001)));

        softly.assertThat(Objects.requireNonNull(wire.pollMessage()).kind()).isEqualTo(WireMessage.Kind.PEER_CLOSED);
        final RawWebSocket.Frame echo = WebSocketWireSupport.onlyFrame(wire.pollWire());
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
        final WebSocketWire wire = WebSocketWire.established(false, WebSocketWireSupport.MAX);

        wire.feed(WebSocketWireSupport.clientFrame(RawWebSocket.CLOSE, true, new byte[0]));

        assertThat(WebSocketWireSupport.onlyFrame(wire.pollWire()).closeStatus())
                .isEqualTo(-1);
    }

    @Test
    void closeCanBeSentOnceAndNotBeforeTheUpgrade() throws IOException {
        final SoftAssertions softly = new SoftAssertions();

        final WebSocketWire wire = WebSocketWire.established(true, WebSocketWireSupport.MAX);

        wire.sendClose(1000);
        wire.sendClose(1011);

        final RawWebSocket.Frame close = WebSocketWireSupport.onlyFrame(wire.pollWire());
        softly.assertThat(close.closeStatus()).isEqualTo(1000);
        softly.assertThat(wire.pollWire()).isEmpty();

        final WebSocketWire serverBefore = WebSocketWire.server("/s", WebSocketWireSupport.MAX);
        serverBefore.sendClose(1000);
        softly.assertThat(serverBefore.closeSent()).isFalse();
        softly.assertThat(serverBefore.established()).isFalse();
        softly.assertThatThrownBy(() -> serverBefore.sendMessage(new byte[1])).isInstanceOf(IOException.class);
        serverBefore.start();
        serverBefore.release();
        serverBefore.feed(new byte[] {1});
        softly.assertAll();
    }

    @Test
    void aServerRejectsAnUnsupportedWebSocketVersionWith426() {
        final MessageWire wire = WebSocketWire.server("/s", WebSocketWireSupport.MAX);

        assertThatThrownBy(() -> wire.feed(WebSocketWireSupport.ascii(WebSocketWireSupport.upgrade(
                        "/s", WebSocketWireSupport.UPGRADE_HEADERS + "Sec-WebSocket-Version: 9\r\n"))))
                .isInstanceOfSatisfying(
                        WireUpgradeException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(426));
    }

    @Test
    void aServerRejectsGarbageAndAMissingVersionWith400() {
        final SoftAssertions softly = new SoftAssertions();

        final MessageWire garbage = WebSocketWire.server("/s", WebSocketWireSupport.MAX);
        final MessageWire noVersion = WebSocketWire.server("/s", WebSocketWireSupport.MAX);

        softly.assertThatThrownBy(() -> garbage.feed(WebSocketWireSupport.ascii("XYZ\r\n\r\n")))
                .isInstanceOf(WireUpgradeException.class);
        softly.assertThatThrownBy(() -> noVersion.feed(WebSocketWireSupport.ascii(
                        WebSocketWireSupport.upgrade("/s", WebSocketWireSupport.UPGRADE_HEADERS))))
                .isInstanceOf(WireUpgradeException.class);
        softly.assertAll();
    }

    @Test
    void aServerRejectsAPost() {
        final MessageWire post = WebSocketWire.server("/s", WebSocketWireSupport.MAX);

        assertThatThrownBy(() -> post.feed(WebSocketWireSupport.ascii(
                        "POST /s HTTP/1.1\r\nHost: h\r\n" + WebSocketWireSupport.UPGRADE_HEADERS + "\r\n")))
                .isInstanceOfSatisfying(
                        WireUpgradeException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(404));
    }
}
