package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointNextDeadlineFixture.FAR;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointCredentialExpiryTest {

    private static final long LONGEST_SECONDS = 0xFFFF_FFFFL;

    static EndpointConfig lifetime(final long seconds) {
        return EndpointConfig.defaults()
                .idleIntervalMs(0)
                .ackTimeoutMs(FAR)
                .authTimeoutMs(FAR)
                .credentialLifetimeSeconds(seconds);
    }

    private static void assertClosedWithNoError(final SoftAssertions softly, final Endpoint server) {
        softly.assertThat(Observed.sent(server)).isEqualTo(HexFrames.CLOSE_NO_ERROR);
        softly.assertThat(Observed.kinds(server)).isEqualTo(Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void theServerClosesWithNoErrorOnlyAfterTheLifetimePassed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.establishedWith(lifetime(1));

        Drive.advance(server, 1000);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        assertClosedWithNoError(softly, server);
        softly.assertAll();
    }

    @Test
    void withoutIdlePingsTheNextDeadlineIsTheExpiry() {
        assertThat(Handshake.establishedWith(lifetime(1)).nextDeadline()).isEqualTo(OptionalLong.of(1001));
    }

    @Test
    void theLifetimeCountsFromTheAuthAckNotFromTheAuth() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Endpoint.server(lifetime(9));
        Drive.receive(server, HexFrames.bytes(HexFrames.PREFACE));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.receive(server, HexFrames.bytes(HexFrames.AUTH_ANONYMOUS));
        final long authenticationId = Drive.drainEvents(server).get(0).authenticationId();
        Drive.advance(server, 500);

        server.completeAuthentication(authenticationId, AuthDecision.PASS, OptionalLong.of(1));

        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(1501));
        softly.assertThat(Observed.sent(server)).endsWith("000100000001");
        softly.assertAll();
    }

    @Test
    void aZeroLifetimeClosesAsSoonAsTimePasses() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.establishedWith(lifetime(0));

        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(1));
        Drive.advance(server, 1);

        assertClosedWithNoError(softly, server);
        softly.assertAll();
    }

    @Test
    void theLongestLifetimeExpiresAtItsOwnTimeWithoutOverflow() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.establishedWith(lifetime(LONGEST_SECONDS));

        softly.assertThat(server.nextDeadlineNanos())
                .isEqualTo(OptionalLong.of((LONGEST_SECONDS * 1000 + 1) * Deadlines.NANOS_PER_MILLI));
        Drive.advance(server, LONGEST_SECONDS * 1000);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        assertClosedWithNoError(softly, server);
        softly.assertAll();
    }

    @Test
    void withoutALifetimeThereIsNoExpiry() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();

        softly.assertThat(server.nextDeadline()).isEmpty();
        Drive.advance(server, LONGEST_SECONDS * 1000);

        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        softly.assertAll();
    }
}
