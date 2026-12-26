package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointCredentialExpiryTest.lifetime;
import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointCredentialExpiryCloseTest {

    private static final int TYPE = 257;

    private static Endpoint withPendingPeerRequest() {
        final Endpoint server = Handshake.establishedWith(lifetime(1));
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(TYPE, 1, "")));
        assertThat(Observed.kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        return server;
    }

    @Test
    void expiryWaitsForPendingStreamsAndClosesOnlyOnce() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = withPendingPeerRequest();

        Drive.advance(server, 1001);
        softly.assertThat(Observed.sent(server)).isEqualTo(HexFrames.closeNoErrorLast(1));
        softly.assertThat(server.nextDeadline()).isEmpty();
        Drive.advance(server, 10_000);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        server.respond(1, Status.OK, HexFrames.emptyBody());

        softly.assertThat(Drive.drainMessages(server)).hasSize(1);
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void expiryDoesNothingAfterCloseWasSent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = withPendingPeerRequest();
        server.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(server);

        softly.assertThat(server.nextDeadline()).isEmpty();
        Drive.advance(server, 1001);

        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        softly.assertThat(server.nextDeadline()).isEmpty();
        softly.assertAll();
    }

    @Test
    void expiryDoesNothingAfterCloseWasReceived() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = withPendingPeerRequest();
        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));

        softly.assertThat(server.nextDeadline()).isEmpty();
        Drive.advance(server, 1001);

        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        softly.assertThat(server.nextDeadline()).isEmpty();
        softly.assertAll();
    }

    @Test
    void theClientDoesNotCloseWhenTheAnnouncedLifetimePasses() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.clientBeforeAuth();
        Drive.receive(client, HexFrames.bytes("0000001600050100000000000000000000000000" + "000100000001"));
        Drive.drainMessages(client);
        Drive.drainEvents(client);

        softly.assertThat(client.nextDeadline()).isEmpty();
        Drive.advance(client, 2000);

        softly.assertThat(Observed.isOpenAndSilent(client)).isTrue();
        softly.assertAll();
    }
}
