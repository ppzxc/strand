package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class EndpointCredentialTest {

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
    void credentialExpiryClosesWithNoError() {
        final Endpoint endpoint = closedByCredentialSignal(0);

        assertThat(Arrays.asList(Observed.sent(endpoint), Observed.kinds(endpoint)))
                .containsExactly(HexFrames.closeWith(0), Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void credentialRevocationClosesWithUnauthenticated() {
        final Endpoint endpoint = closedByCredentialSignal(7);

        assertThat(Arrays.asList(Observed.sent(endpoint), Observed.kinds(endpoint)))
                .containsExactly(HexFrames.closeWith(7), Collections.singletonList(Event.Kind.CLOSED));
    }

    private static Endpoint closedByCredentialSignal(final int errorCode) {
        final Endpoint endpoint = Handshake.established();
        Drive.drainMessages(endpoint);
        Drive.drainEvents(endpoint);
        endpoint.close(errorCode);
        return endpoint;
    }
}
