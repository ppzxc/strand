package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointDeferredAuthenticationLifetimeTest {

    static final String ACK_NO_TTL = "0000001000050100000000000000000000000000";

    static String passAndCollectAck(final OptionalLong lifetime, final EndpointConfig config) {
        final Endpoint server = Endpoint.server(config);
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));
        final long authenticationId = Drive.drainEvents(server).get(0).authenticationId();
        Drive.drainMessages(server);
        server.completeAuthentication(authenticationId, AuthDecision.PASS, lifetime);
        final StringBuilder sent = new StringBuilder();
        for (final OutboundMessage message : Drive.drainMessages(server)) {
            sent.append(EndpointTest.hex(message.bytes()));
        }
        return sent.toString();
    }

    @Test
    void passDecisionCarriesTheCredentialLifetimeIntoAuthAck() {
        assertThat(passAndCollectAck(OptionalLong.of(300), EndpointConfig.defaults()))
                .isEqualTo("000000160005010000000000000000000000000000010000012c");
    }

    @Test
    void lifetimeComesFromTheDecisionNotFromTheConnectionConfig() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(passAndCollectAck(
                        OptionalLong.of(7), EndpointConfig.defaults().credentialLifetimeSeconds(60)))
                .endsWith("000100000007");
        softly.assertThat(passAndCollectAck(
                        OptionalLong.empty(), EndpointConfig.defaults().credentialLifetimeSeconds(60)))
                .isEqualTo(ACK_NO_TTL);
        softly.assertAll();
    }

    @Test
    void passWithoutLifetimeAnnouncesNone() {
        assertThat(passAndCollectAck(OptionalLong.empty(), EndpointConfig.defaults()))
                .isEqualTo(ACK_NO_TTL);
    }

    @Test
    void maximumUnsignedLifetimeIsCarried() {
        assertThat(passAndCollectAck(OptionalLong.of(0xFFFF_FFFFL), EndpointConfig.defaults()))
                .endsWith("ffffffff");
    }

    @Test
    void lifetimeOutOfUnsigned32BitRangeIsRejected() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Endpoint.server(EndpointConfig.defaults());
        softly.assertThatThrownBy(() -> server.completeAuthentication(1, AuthDecision.PASS, OptionalLong.of(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        softly.assertThatThrownBy(
                        () -> server.completeAuthentication(1, AuthDecision.PASS, OptionalLong.of(0x1_0000_0000L)))
                .isInstanceOf(IllegalArgumentException.class);
        softly.assertAll();
    }

    @Test
    void lifetimeExpiringDoesNotCloseTheConnection() {
        final Endpoint server = Endpoint.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));
        final long authenticationId = Drive.drainEvents(server).get(0).authenticationId();
        server.completeAuthentication(authenticationId, AuthDecision.PASS, OptionalLong.of(1));
        Drive.drainMessages(server);

        Drive.advance(server, 3_600_000);

        assertThat(Drive.drainEvents(server)).noneMatch(e -> e.kind() == Event.Kind.CLOSED);
    }
}
