package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

abstract class EndpointPart7 extends EndpointPart6 {

    @Test
    void serverCanAnnounceCredentialLifetimeInAuthAck() {
        final Endpoint server =
                Handshake.serverAfterPreface(EndpointConfig.defaults().credentialLifetimeSeconds(60));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.AUTH_ANONYMOUS));

        assertThat(Observed.sent(server)).isEqualTo("000000160005010000000000000000000000000000010000003c");
    }

    @Test
    void credentialExpiryRequestsGracefulClose() {
        final Endpoint server = Handshake.established();

        server.credentialExpired();

        assertThat(Arrays.asList(Observed.sent(server), Observed.kinds(server)))
                .containsExactly(HexFrames.CLOSE_NO_ERROR, Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void serverCredentialExpiryRequiresAuthGate() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Assertions.assertThrows(
                IllegalStateException.class,
                server::credentialExpired,
                "server credential expiry requires the auth gate");
    }

    @Test
    void clientCredentialRevocationRequiresAuthGate() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());

        Assertions.assertThrows(
                IllegalStateException.class,
                client::credentialRevoked,
                "client credential revocation requires the auth gate");
    }

    @Test
    void credentialRevocationRequestsUnauthenticatedCloseOnlyOnce() {
        final Endpoint server = Handshake.established();

        server.credentialRevoked();
        server.credentialRevoked();

        assertThat(Arrays.asList(
                        Observed.sent(server)
                                .contains("0000001c0003000000000000000000000000000000000007" + HexFrames.NO_STREAM),
                        Observed.kinds(server)))
                .containsExactly(true, Collections.singletonList(Event.Kind.CLOSED));
    }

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

    @Override
    boolean isEndpointPart6() {
        return true;
    }

    abstract boolean isEndpointPart7();
}
