package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collections;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart7 extends EndpointPart6 {

    @Test
    void serverCanAnnounceCredentialLifetimeInAuthAck() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().credentialLifetimeSeconds(60));
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        assertThat(sent(server)).isEqualTo("000000160005010000000000000000000000000000010000003c");
    }

    @Test
    void credentialExpiryRequestsGracefulClose() {
        final Endpoint server = established();

        server.credentialExpired();

        assertThat(Arrays.asList(sent(server), kinds(server)))
                .containsExactly(CLOSE_NO_ERROR, Collections.singletonList(Event.Kind.CLOSED));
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
        final Endpoint server = established();

        server.credentialRevoked();
        server.credentialRevoked();

        assertThat(Arrays.asList(
                        sent(server).contains("0000001c0003000000000000000000000000000000000007" + NO_STREAM),
                        kinds(server)))
                .containsExactly(true, Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void serverSendsItsHelloRightAfterThePreface() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().maxFrameSize(16_384));

        Drive.receive(server, bytes(PREFACE));

        assertThat(Arrays.asList(sent(server), Drive.drainEvents(server)))
                .containsExactly(
                        "0000002200010000000000000000000000000000" + "0001000040000002000000640003" + "00000000",
                        Collections.emptyList());
    }

    @Test
    void prefaceReservedBytesAreIgnored() {
        final Endpoint server = server();

        Drive.receive(server, bytes("c0de53545230ffff"));

        assertThat(sent(server)).isEqualTo("0000002200010000000000000000000000000000" + HELLO_DEFAULTS);
    }

    @Test
    void wrongPrefaceClosesSilently() {
        final Endpoint server = server();

        Drive.receive(server, bytes("c0de535452310000"));

        assertClosedSilently(server);
    }

    @Override
    boolean isEndpointPart6() {
        return true;
    }

    abstract boolean isEndpointPart7();
}
