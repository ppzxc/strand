package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class EndpointDeferredPingTest {

    @Test
    void deferredPingKeepsItsPlaceAmongDeferredRequestsWhenTheGateOpens() {
        final Endpoint before = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(before);
        before.request(257, new byte[0]);
        before.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        before.request(257, new byte[0]);
        Drive.receive(before, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(before, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.receive(before, HexFrames.bytes(HexFrames.AUTH_ACK));

        final Endpoint after = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(after);
        after.request(257, new byte[0]);
        after.request(257, new byte[0]);
        after.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        Drive.receive(after, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(after, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.receive(after, HexFrames.bytes(HexFrames.AUTH_ACK));

        final String pingFrame = "0000001800020000000000000000000000000000" + "0102030405060708";
        assertThat(Arrays.asList(Observed.sent(before), Observed.sent(after)))
                .containsExactly(
                        HexFrames.HELLO_ACK
                                + HexFrames.AUTH_ANONYMOUS
                                + pingFrame
                                + HexFrames.requestFrame(257, Long.MAX_VALUE, "")
                                + HexFrames.CLOSE_NO_ERROR,
                        HexFrames.HELLO_ACK
                                + HexFrames.AUTH_ANONYMOUS
                                + HexFrames.requestFrame(257, Long.MAX_VALUE, "")
                                + HexFrames.CLOSE_NO_ERROR);
    }

    @Test
    void pingWaitsBeforeTheServerReceivesHello() {
        Observed.assertOpenAndSilent(serverWithDeferredPing());
    }

    @Test
    void pingWaitsUntilTheAuthGateOpens() {
        assertThat(Observed.sent(serverAfterHelloAckWithDeferredPing())).isEqualTo(HexFrames.HELLO_ACK);
    }

    @Test
    void authGateFlushesTheDeferredPing() {
        final Endpoint server = serverAfterHelloAckWithDeferredPing();
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.AUTH_ANONYMOUS));

        assertThat(Observed.sent(server))
                .isEqualTo(HexFrames.AUTH_ACK + "0000001800020000000000000000000000000000" + "0102030405060708");
    }

    @Test
    void deferredRequestAndPingKeepTheBytesGivenAtCallTime() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);
        final byte[] extensions = HexFrames.bytes("0a0b");
        final byte[] pingPayload = HexFrames.bytes(HexFrames.PING_PAYLOAD);
        client.request(257, extensions);
        client.ping(pingPayload);
        extensions[0] = 0x7f;
        pingPayload[0] = 0x7f;

        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));

        assertThat(Observed.sent(client))
                .isEqualTo(HexFrames.HELLO_ACK + HexFrames.AUTH_ANONYMOUS + "0000001800020000000000000000000000000000"
                        + "0102030405060708" + "00000012010100000000000000000001" + "0000" + "0000" + "0a0b");
    }

    private static Endpoint serverWithDeferredPing() {
        final Endpoint server = Handshake.serverAfterPreface();
        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        return server;
    }

    private static Endpoint serverAfterHelloAckWithDeferredPing() {
        final Endpoint server = serverWithDeferredPing();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        return server;
    }
}
