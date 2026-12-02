package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart20 extends EndpointPart19 {

    @Test
    void applicationFrameBeforeTheAuthGateIsAProtocolError() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        assertClosedWithProtocolError(server);
    }

    @Test
    void clientFirstFrameChecksCloseSilently() {
        for (final String frame : new String[] {
            "0000001c0003000000000000000000000000000000000001" + NO_STREAM,
            HELLO_ACK,
            "0000001600010000000000000000000100000000000200000064"
        }) {
            final Endpoint client = client();
            Drive.drainMessages(client);

            Drive.receive(client, bytes(frame));

            assertClosedSilently(client);
        }
    }

    @Test
    void clientRejectsAServerHelloOutsideTheRangeWithProtocolError() {
        final Endpoint client = client();
        Drive.drainMessages(client);

        Drive.receive(client, bytes(helloWith("000100003fff")));

        assertClosedWithProtocolError(client);
    }

    @Test
    void clientFirstFrameHelloAboveItsOwnLimitClosesWithProtocolError() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().maxFrameSize(16_384));
        Drive.drainMessages(client);

        Drive.receive(client, bytes("00003ffd 0001 00 00 0000000000000000 0000 0000"));

        assertClosedWithProtocolError(client);
    }

    @Test
    void clientPingBeforeTheServerAckClosesWithProtocolError() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.drainMessages(client);

        Drive.receive(client, bytes(PING));

        assertClosedWithProtocolError(client);
    }

    @Test
    void clientWaitIsNotResetByTheServerHello() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.drainMessages(client);
        Drive.advance(client, 999);
        Drive.receive(client, bytes(HELLO));
        Drive.drainMessages(client);
        final boolean quietAfterHello = Drive.drainEvents(client).isEmpty();

        Drive.advance(client, 2);

        assertThat(Arrays.asList(quietAfterHello, isClosedUnresponsive(client))).containsExactly(true, true);
    }

    @Test
    void clientClosesWhenTheAckDoesNotComeInTime() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.drainMessages(client);

        Drive.advance(client, 999);
        final boolean openBeforeTimeout = isOpenAndSilent(client);
        Drive.advance(client, 2);

        assertThat(Arrays.asList(openBeforeTimeout, isClosedUnresponsive(client)))
                .containsExactly(true, true);
    }

    @Test
    void closeIsSendableBeforeAckingThePeerHello() {
        final Endpoint client = client();
        Drive.drainMessages(client);

        client.close(ErrorCode.NO_ERROR);

        assertThat(sent(client)).isEqualTo(CLOSE_NO_ERROR);
    }

    @Override
    boolean isEndpointPart19() {
        return true;
    }

    abstract boolean isEndpointPart20();
}
