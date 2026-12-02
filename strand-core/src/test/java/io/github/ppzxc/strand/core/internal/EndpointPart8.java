package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart8 extends EndpointPart7 {

    @Test
    void anHttpRequestInPlaceOfThePrefaceClosesSilently() {
        final Endpoint server = server();

        Drive.receive(server, bytes("474554202f204854"));

        assertClosedSilently(server);
    }

    @Test
    void aPartialPrefaceWaitsForTheRest() {
        final Endpoint server = server();

        Drive.receive(server, bytes("c0de5354"));

        assertOpenAndSilent(server);
    }

    @Test
    void helloIsAcknowledgedWithAnEmptyAckHello() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes(HELLO));

        assertThat(sent(server)).isEqualTo(HELLO_ACK);
    }

    @Test
    void ackHelloProducesNoOutput() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, bytes(HELLO_ACK));

        assertOpenAndSilent(server);
    }

    @Test
    void pingIsAnsweredWithTheSameEightBytesAndAckFlag() {
        final Endpoint server = established();

        Drive.receive(server, bytes(PING));

        assertThat(sent(server)).isEqualTo(PING_ACK);
    }

    @Test
    void anAckPingIsNotAnswered() {
        final Endpoint server = established();

        Drive.receive(server, bytes(PING_ACK));

        assertOpenAndSilent(server);
    }

    @Test
    void bytesMaySplitAtAnyPosition() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = serverAfterPreface();

        for (final byte b : bytes(HELLO)) {
            softly.assertThat(Drive.drainMessages(server)).isEmpty();
            Drive.receive(server, oneByte(b));
        }

        softly.assertThat(sent(server)).isEqualTo(HELLO_ACK);
        softly.assertAll();
    }

    @Test
    void drainReturnsEachOutputOnce() {
        final Endpoint server = server();
        Drive.receive(server, bytes(PREFACE));

        assertThat(Arrays.asList(
                        Drive.drainMessages(server).isEmpty(),
                        Drive.drainMessages(server).isEmpty()))
                .containsExactly(false, true);
    }

    @Override
    boolean isEndpointPart7() {
        return true;
    }

    abstract boolean isEndpointPart8();
}
