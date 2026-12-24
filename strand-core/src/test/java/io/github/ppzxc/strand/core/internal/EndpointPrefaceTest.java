package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointPrefaceTest {

    @Test
    void serverSendsItsHelloRightAfterThePreface() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().maxFrameSize(16_384));

        Drive.receive(server, HexFrames.bytes(HexFrames.PREFACE));

        assertThat(Arrays.asList(Observed.sent(server), Drive.drainEvents(server)))
                .containsExactly(
                        "0000002200010000000000000000000000000000" + "0001000040000002000000640003" + "00000000",
                        Collections.emptyList());
    }

    @Test
    void prefaceReservedBytesAreIgnored() {
        final Endpoint server = server();

        Drive.receive(server, HexFrames.bytes("c0de53545230ffff"));

        assertThat(Observed.sent(server))
                .isEqualTo("0000002200010000000000000000000000000000" + HexFrames.HELLO_DEFAULTS);
    }

    @Test
    void wrongPrefaceClosesSilently() {
        final Endpoint server = server();

        Drive.receive(server, HexFrames.bytes("c0de535452310000"));

        Observed.assertClosedSilently(server);
    }

    @Test
    void anHttpRequestInPlaceOfThePrefaceClosesSilently() {
        final Endpoint server = server();

        Drive.receive(server, HexFrames.bytes("474554202f204854"));

        Observed.assertClosedSilently(server);
    }

    @Test
    void aPartialPrefaceWaitsForTheRest() {
        final Endpoint server = server();

        Drive.receive(server, HexFrames.bytes("c0de5354"));

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void bytesMaySplitAtAnyPosition() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.serverAfterPreface();

        for (final byte b : HexFrames.bytes(HexFrames.HELLO)) {
            softly.assertThat(Drive.drainMessages(server)).isEmpty();
            Drive.receive(server, oneByte(b));
        }

        softly.assertThat(Observed.sent(server)).isEqualTo(HexFrames.HELLO_ACK);
        softly.assertAll();
    }

    @Test
    void drainReturnsEachOutputOnce() {
        final Endpoint server = server();
        Drive.receive(server, HexFrames.bytes(HexFrames.PREFACE));

        assertThat(Arrays.asList(
                        Drive.drainMessages(server).isEmpty(),
                        Drive.drainMessages(server).isEmpty()))
                .containsExactly(false, true);
    }

    @Test
    void drainMessagesReturnsEachSentMessageOnceInTheOrderSent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.client();

        final List<OutboundMessage> messages = Drive.drainMessages(client);

        softly.assertThat(messages).hasSize(2);
        softly.assertThat(HexFrames.hex(messages.get(0).bytes())).isEqualTo(HexFrames.PREFACE);
        softly.assertThat(HexFrames.hex(messages.get(1).bytes()))
                .isEqualTo("00000022" + "00010000" + "0000000000000000" + "00000000" + HexFrames.HELLO_DEFAULTS);
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    private static Endpoint server() {
        return Drive.server(EndpointConfig.defaults().idleIntervalMs(0));
    }

    private static byte[] oneByte(final byte value) {
        return new byte[] {value};
    }
}
