package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.netty.internal.MessageWire;
import io.github.ppzxc.strand.netty.internal.WebSocketWire;
import io.github.ppzxc.strand.netty.internal.WireUpgradeException;
import java.io.IOException;
import java.net.URI;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class WebSocketWireMoreTest {
    @Test
    void aClientRejectsANon101ResponseAndGarbage() throws IOException {
        final SoftAssertions softly = new SoftAssertions();

        final MessageWire refused = WebSocketWire.client(URI.create("ws://h:1/s"), WebSocketWireSupport.MAX);
        refused.start();
        softly.assertThat(refused.pollWire()).isNotEmpty();
        final MessageWire garbage = WebSocketWire.client(URI.create("ws://h:1/s"), WebSocketWireSupport.MAX);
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
}
