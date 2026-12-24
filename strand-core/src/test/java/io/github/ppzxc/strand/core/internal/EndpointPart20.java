package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

abstract class EndpointPart20 extends EndpointPart19 {

    @Test
    void applicationFrameBeforeTheAuthGateIsAProtocolError() {
        final Endpoint server = Handshake.serverAfterPreface();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void clientFirstFrameChecksCloseSilently() {
        for (final String frame : new String[] {
            "0000001c0003000000000000000000000000000000000001" + HexFrames.NO_STREAM,
            HexFrames.HELLO_ACK,
            "0000001600010000000000000000000100000000000200000064"
        }) {
            final Endpoint client = Handshake.client();
            Drive.drainMessages(client);

            Drive.receive(client, HexFrames.bytes(frame));

            Observed.assertClosedSilently(client);
        }
    }

    @Test
    void clientRejectsAServerHelloOutsideTheRangeWithProtocolError() {
        final Endpoint client = Handshake.client();
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.helloWith("000100003fff")));

        Observed.assertClosedWithProtocolError(client);
    }

    @Test
    void clientFirstFrameHelloAboveItsOwnLimitClosesWithProtocolError() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().maxFrameSize(16_384));
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes("00003ffd 0001 00 00 0000000000000000 0000 0000"));

        Observed.assertClosedWithProtocolError(client);
    }

    @Test
    void clientPingBeforeTheServerAckClosesWithProtocolError() {
        final Endpoint client = Handshake.client();
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.PING));

        Observed.assertClosedWithProtocolError(client);
    }

    @Test
    void clientWaitIsNotResetByTheServerHello() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.drainMessages(client);
        Drive.advance(client, 999);
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(client);
        final boolean quietAfterHello = Drive.drainEvents(client).isEmpty();

        Drive.advance(client, 2);

        assertThat(Arrays.asList(quietAfterHello, Observed.isClosedUnresponsive(client)))
                .containsExactly(true, true);
    }

    @Test
    void clientClosesWhenTheAckDoesNotComeInTime() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.drainMessages(client);

        Drive.advance(client, 999);
        final boolean openBeforeTimeout = Observed.isOpenAndSilent(client);
        Drive.advance(client, 2);

        assertThat(Arrays.asList(openBeforeTimeout, Observed.isClosedUnresponsive(client)))
                .containsExactly(true, true);
    }

    @Test
    void closeIsSendableBeforeAckingThePeerHello() {
        final Endpoint client = Handshake.client();
        Drive.drainMessages(client);

        client.close(ErrorCode.NO_ERROR);

        assertThat(Observed.sent(client)).isEqualTo(HexFrames.CLOSE_NO_ERROR);
    }

    @Override
    boolean isEndpointPart19() {
        return true;
    }

    abstract boolean isEndpointPart20();
}
