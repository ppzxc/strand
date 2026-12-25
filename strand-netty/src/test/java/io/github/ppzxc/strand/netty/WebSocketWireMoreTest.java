package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.netty.internal.MessageWire;
import io.github.ppzxc.strand.netty.internal.WebSocketWire;
import io.github.ppzxc.strand.netty.internal.WireMessage;
import io.github.ppzxc.strand.netty.internal.WireUpgradeException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Collections;
import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class WebSocketWireMoreTest {
    @Test
    void aClientRejectsANon101ResponseAndGarbage() throws IOException {
        final SoftAssertions softly = new SoftAssertions();

        final MessageWire refused =
                WebSocketWire.client(URI.create("ws://h:1/s"), WebSocketWireSupport.MAX, Collections.emptyList());
        refused.start();
        softly.assertThat(refused.pollWire()).isNotEmpty();
        final MessageWire garbage =
                WebSocketWire.client(URI.create("ws://h:1/s"), WebSocketWireSupport.MAX, Collections.emptyList());
        garbage.start();

        softly.assertThatThrownBy(() ->
                        refused.feed(WebSocketWireSupport.ascii("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n")))
                .isInstanceOfSatisfying(
                        WireUpgradeException.class,
                        e -> softly.assertThat(e.httpStatus()).isEqualTo(404));
        softly.assertThatThrownBy(() -> garbage.feed(WebSocketWireSupport.ascii("XYZ\r\n\r\n")))
                .isInstanceOf(WireUpgradeException.class);
        softly.assertAll();
    }

    @Test
    void aClientWithoutAnUpgradeRequestIsNotEstablishedAndSendsNothing() {
        final SoftAssertions softly = new SoftAssertions();

        final MessageWire server = WebSocketWire.server("/s", WebSocketWireSupport.MAX);

        softly.assertThat(server.established()).isFalse();
        softly.assertThat(server.wirePending()).isFalse();
        softly.assertThat(server.pollWire()).isEmpty();
        softly.assertThat(server.pollMessage()).isNull();
        softly.assertAll();
    }

    @Test
    void unreadPongsAreReplacedByOneAnswerToTheLatestPing() throws IOException {
        final SoftAssertions softly = new SoftAssertions();
        final WebSocketWire wire = WebSocketWire.established(false, WebSocketWireSupport.MAX);

        wire.feed(WebSocketWireSupport.clientFrame(RawWebSocket.PING, true, new byte[] {1}));
        wire.feed(WebSocketWireSupport.clientFrame(RawWebSocket.PING, true, new byte[] {2}));
        wire.feed(WebSocketWireSupport.clientFrame(RawWebSocket.PING, true, new byte[] {3}));

        softly.assertThat(wire.wirePending()).isTrue();
        softly.assertThat(wire.pollWire())
                .isEqualTo(RawWebSocket.encode(RawWebSocket.PONG, true, new byte[] {3}, false));
        softly.assertThat(wire.wirePending()).isFalse();
        softly.assertThat(wire.pollWire()).isEmpty();
        softly.assertAll();
    }

    @Test
    void anUnreadPongIsSentBeforeTheCloseFrame() throws IOException {
        final WebSocketWire wire = WebSocketWire.established(false, WebSocketWireSupport.MAX);

        wire.feed(WebSocketWireSupport.clientFrame(RawWebSocket.PING, true, new byte[] {7}));
        wire.sendClose(1000);

        final InputStream sent = new ByteArrayInputStream(wire.pollWire());
        assertThat(RawWebSocket.read(sent).opcode).isEqualTo(RawWebSocket.PONG);
        assertThat(RawWebSocket.read(sent).opcode).isEqualTo(RawWebSocket.CLOSE);
    }

    @Test
    void whatWasDecodedBeforeAnInvalidFrameComesFirst() throws IOException {
        final WebSocketWire wire = WebSocketWire.established(false, WebSocketWireSupport.MAX);
        final ByteArrayOutputStream input = new ByteArrayOutputStream();
        input.write(WebSocketWireSupport.clientFrame(RawWebSocket.BINARY, true, new byte[] {1}));
        input.write(WebSocketWireSupport.clientFrame(RawWebSocket.BINARY, true, new byte[] {2}));
        input.write(RawWebSocket.encode(RawWebSocket.BINARY, true, new byte[] {3}, false));

        wire.feed(input.toByteArray());

        assertThat(Objects.requireNonNull(wire.pollMessage()).bytes()).containsExactly(1);
        assertThat(Objects.requireNonNull(wire.pollMessage()).bytes()).containsExactly(2);
        assertThat(Objects.requireNonNull(wire.pollMessage()).kind()).isEqualTo(WireMessage.Kind.UNSUPPORTED);
        assertThat(wire.pollMessage()).isNull();
    }
}
