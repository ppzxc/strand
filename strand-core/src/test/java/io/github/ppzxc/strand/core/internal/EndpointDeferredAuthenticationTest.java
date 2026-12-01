package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
@PolicyException(
        rule = "PMD.AvoidDuplicateLiterals",
        reason = "Repeated literal frames remain independent wire inputs in deferred-authentication scenarios.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class EndpointDeferredAuthenticationTest {
    private static final String ACK_NO_TTL = "0000001000050100000000000000000000000000";

    @Test
    void partialEventCollectionLeavesLaterRequestsEligibleForRefusal() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Endpoint.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));
        server.completeAuthentication(Drive.drainEvents(server).get(0).authenticationId(), AuthDecision.PASS);
        Drive.drainMessages(server);
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        Drive.receive(server, Frames.request(257, 3, new byte[0]));

        softly.assertThat(server.drainEvents(1))
                .singleElement()
                .satisfies(e -> softly.assertThat(e.streamId()).isEqualTo(1));
        server.close(ErrorCode.INTERNAL_ERROR);
        softly.assertThat(server.drainEvents(1)).extracting(Event::kind).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(Drive.drainMessages(server))
                .anySatisfy(
                        message -> softly.assertThat(message.bytes()).isEqualTo(Frames.reset(3, ErrorCode.REFUSED)));
        softly.assertAll();
    }

    @Test
    void boundedEventCollectionPreservesRemainingEventsInOrder() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Endpoint.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        final byte[] auth = EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553");
        Drive.receive(server, auth);
        Drive.receive(server, auth);

        softly.assertThat(server.drainEvents(1))
                .extracting(Event::kind)
                .containsExactly(Event.Kind.AUTHENTICATION_REQUIRED);
        softly.assertThat(server.drainEvents(1)).extracting(Event::kind).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(server.drainEvents(1)).isEmpty();
        softly.assertAll();
    }

    @Test
    void requestAfterAuthenticationIsReportedWithoutAnyAutomaticRefusal() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Endpoint.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));
        final long authenticationId = Drive.drainEvents(server).get(0).authenticationId();
        server.completeAuthentication(authenticationId, AuthDecision.PASS);
        Drive.drainMessages(server);

        Drive.receive(server, Frames.request(257, 1, new byte[0]));

        softly.assertThat(Drive.drainEvents(server))
                .extracting(Event::kind)
                .containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        server.refuseRequest(1);
        softly.assertThat(Drive.drainMessages(server))
                .singleElement()
                .satisfies(message -> softly.assertThat(message.bytes()).isEqualTo(Frames.reset(1, ErrorCode.REFUSED)));
        softly.assertAll();
    }

    @Test
    void lateAuthenticationDoesNotReopenClosedConnection() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Endpoint.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));
        final long authenticationId = Drive.drainEvents(server).get(0).authenticationId();
        server.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(server);
        Drive.drainMessages(server);

        server.completeAuthentication(authenticationId, AuthDecision.PASS);

        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void duplicateAuthenticationWhileDecisionPendingClosesConnection() {
        final Endpoint server = Endpoint.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        final byte[] auth = EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553");
        Drive.receive(server, auth);
        Drive.drainEvents(server);
        Drive.receive(server, auth);

        assertThat(Drive.drainEvents(server)).extracting(Event::kind).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void authenticationIsRequestedWithoutCallingUserCode() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Endpoint.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.drainMessages(server);
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));

        final Event event = Drive.drainEvents(server).get(0);
        softly.assertThat(event.kind()).isEqualTo(Event.Kind.AUTHENTICATION_REQUIRED);
        softly.assertThat(event.authenticationMechanism()).hasValue("ANONYMOUS");
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        server.completeAuthentication(2, AuthDecision.PASS);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        server.completeAuthentication(event.authenticationId(), AuthDecision.PASS);
        softly.assertThat(Drive.drainMessages(server)).hasSize(1);
        server.completeAuthentication(event.authenticationId(), AuthDecision.PASS);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertAll();
    }

    private static Endpoint authPending() {
        final Endpoint server = Endpoint.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));
        Drive.drainMessages(server);
        return server;
    }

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

    private static String passAndCollectAck(final OptionalLong lifetime, final EndpointConfig config) {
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
