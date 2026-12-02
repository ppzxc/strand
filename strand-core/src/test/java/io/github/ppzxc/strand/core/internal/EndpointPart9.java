package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart9 extends EndpointPart8 {

    @Test
    void firstFrameThatIsNotHelloClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes(PING));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameWithAnApplicationTypeClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("0000001001010000000000000000000100000000"));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameWithAReservedControlTypeClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("0000001000050000000000000000000000000000"));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameWithANonzeroStreamIdClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("0000001000010000000000000000000100000000"));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameWithTheAckFlagClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes(HELLO_ACK));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameWithAnUndefinedFlagClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("0000001000018000000000000000000000000000"));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameWithLengthBelowTheMinimumClosesSilently() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("00000004"));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameStatusAndReservedAreNotChecked() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("00000010000100ff00000000000000000000ffff"));

        assertThat(sent(server)).isEqualTo(HELLO_ACK);
    }

    @Override
    boolean isEndpointPart8() {
        return true;
    }

    abstract boolean isEndpointPart9();
}
