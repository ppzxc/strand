package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class EndpointServerAuthTest {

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
    void serverHandsTheAuthToTheApplicationAndAnswersAuthAckWhenItPasses() {
        final List<String> seen = new ArrayList<>();
        final Endpoint server = Handshake.serverAfterPreface(EndpointConfig.defaults(), (mechanism, credentials) -> {
            seen.add(mechanism + ":" + HexFrames.hex(credentials));
            return AuthDecision.PASS;
        });
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(
                server,
                HexFrames.bytes("0000001e00050000" + "0000000000000000" + "00000000" + "05" + "504c41494e"
                        + "0075736572007077"));

        assertThat(Arrays.asList(seen, Observed.sent(server)))
                .containsExactly(Collections.singletonList("PLAIN:0075736572007077"), HexFrames.AUTH_ACK);
    }

    @Test
    void serverClosesWithUnauthenticatedAndNoReasonWhenTheApplicationRejects() {
        final Endpoint server = serverAwaitingAuth((m, c) -> AuthDecision.REJECT);

        Drive.receive(server, HexFrames.bytes(HexFrames.AUTH_ANONYMOUS));

        assertThat(Arrays.asList(Observed.sent(server), Observed.kinds(server)))
                .containsExactly(HexFrames.closeWith(7), Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void serverClosesWithInternalErrorWhenTheAuthenticationFailsTransiently() {
        final Endpoint server = serverAwaitingAuth((m, c) -> AuthDecision.TRANSIENT_FAILURE);

        Drive.receive(server, HexFrames.bytes(HexFrames.AUTH_ANONYMOUS));

        assertThat(Arrays.asList(Observed.sent(server), Observed.kinds(server)))
                .containsExactly(HexFrames.closeWith(2), Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void applicationFrameBeforeTheAuthGateIsAProtocolError() {
        final Endpoint server = Handshake.serverAfterPreface();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));

        Observed.assertClosedWithProtocolError(server);
    }

    private static Endpoint serverAwaitingAuth(final EndpointDriver.Authentication authentication) {
        final Endpoint server = Handshake.serverAfterPreface(EndpointConfig.defaults(), authentication);
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);
        return server;
    }
}
