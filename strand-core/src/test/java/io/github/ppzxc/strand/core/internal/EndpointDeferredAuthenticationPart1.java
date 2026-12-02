package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointDeferredAuthenticationPart1 extends EndpointDeferredAuthenticationPart0 {

    @Test
    void specInputIsStillProcessedWhileTheHandlerIsPreparing() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = authPending();
        server.completeAuthentication(1, AuthDecision.PASS);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, EndpointTest.bytes("00000018 0002 00 00 0000000000000000 0000 0000 0102030405060708"));

        softly.assertThat(Drive.drainMessages(server))
                .singleElement()
                .satisfies(message -> softly.assertThat(message.bytes()[5]).isEqualTo((byte) 2));
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void requestBeforeTheAuthGateOpensIsAProtocolErrorWhileTheDecisionIsPending() {
        final Endpoint server = authPending();

        Drive.receive(server, Frames.request(257, 1, new byte[0]));

        assertThat(Drive.drainEvents(server))
                .extracting(Event::kind)
                .containsExactly(Event.Kind.AUTHENTICATION_REQUIRED, Event.Kind.CLOSED);
    }

    @Test
    void failedDecisionSendsNoAcknowledgementAndEndsTheConnection() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = authPending();

        server.completeAuthentication(1, AuthDecision.REJECT);

        softly.assertThat(Drive.drainEvents(server)).extracting(Event::kind).contains(Event.Kind.CLOSED);
        server.completeAuthentication(1, AuthDecision.PASS);
        softly.assertThat(Drive.drainMessages(server))
                .noneSatisfy(message -> softly.assertThat(message.bytes()).hasSize(20));
        softly.assertAll();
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

    @Override
    boolean isEndpointDeferredAuthenticationPart0() {
        return true;
    }

    abstract boolean isEndpointDeferredAuthenticationPart1();
}
