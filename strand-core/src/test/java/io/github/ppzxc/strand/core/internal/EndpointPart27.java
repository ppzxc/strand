package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.List;
import java.util.Locale;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
@PolicyException(
        rule = "PMD.AvoidDuplicateLiterals",
        reason = "Repeated hex fragments are independent wire-protocol fixtures with exact expected bytes.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
abstract class EndpointPart27 extends EndpointPart26 {

    @Test
    void lastRespondWhileClosingClosesTheConnection() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        server.close(0);
        Drive.drainMessages(server);

        server.respond(1, 0, new byte[0]);

        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void respondToAnUnknownStreamDoesNothing() {
        final Endpoint server = established();

        server.respond(1, 0, new byte[0]);

        assertOpenAndSilent(server);
    }

    @Test
    void respondCarriesThePayloadInTheResponseFrame() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(258, 1, "")));
        Drive.drainEvents(server);

        server.respond(1, 0, bytes("cafe01"));

        assertThat(sent(server)).isEqualTo("00000013010200000000000000000001" + "0000" + "0000" + "cafe01");
    }

    @Test
    void respondPayloadUpToThePeerMaxFrameSizeIsSent() {
        final Endpoint server = establishedServerWithPeerFrameSize(MIN_FRAME_SIZE);

        server.respond(1, 0, new byte[MIN_FRAME_SIZE - EMPTY_FRAME_SIZE]);

        assertThat(concat(Drive.drainMessages(server))).hasSize(MIN_FRAME_SIZE);
    }

    @Test
    void respondPayloadOverThePeerMaxFrameSizeIsRejectedWithoutSendingOrFreeingTheStream() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedServerWithPeerFrameSize(MIN_FRAME_SIZE);

        softly.assertThat(throwsIllegalArgumentException(
                        () -> server.respond(1, 0, new byte[MIN_FRAME_SIZE - EMPTY_FRAME_SIZE + 1])))
                .isTrue();

        softly.assertThat(sent(server)).isEmpty();
        server.respond(1, 0, new byte[0]);
        softly.assertThat(sent(server)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Test
    void requestPayloadUpToThePeerMaxFrameSizeIsSent() {
        final Endpoint client = establishedClientWithPeerFrameSize(MIN_FRAME_SIZE);

        client.request(257, new byte[MIN_FRAME_SIZE - EMPTY_FRAME_SIZE]);

        assertThat(concat(Drive.drainMessages(client))).hasSize(MIN_FRAME_SIZE);
    }

    @Test
    void requestPayloadOverThePeerMaxFrameSizeIsRejectedWithoutSendingOrUsingTheNumber() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClientWithPeerFrameSize(MIN_FRAME_SIZE);

        softly.assertThat(throwsIllegalArgumentException(
                        () -> client.request(257, new byte[MIN_FRAME_SIZE - EMPTY_FRAME_SIZE + 1])))
                .isTrue();

        softly.assertThat(sent(client)).isEmpty();
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        client.request(257, new byte[0]);
        softly.assertThat(sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Test
    void requestDeferredBeforeTheAuthGateFailsLocallyWhenItsFrameIsOverThePeerMaxFrameSize() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client();
        Drive.drainMessages(client);
        client.request(257, new byte[MIN_FRAME_SIZE - EMPTY_FRAME_SIZE + 1]);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.receive(client, bytes(helloWith("0001" + String.format(Locale.ROOT, "%08x", MIN_FRAME_SIZE))));

        softly.assertThat(sent(client)).isEqualTo(HELLO_ACK + AUTH_ANONYMOUS);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events.get(0).kind()).isEqualTo(Event.Kind.AUTHENTICATED);
        softly.assertThat(localUnavailableEvents(events.subList(1, events.size())))
                .isTrue();
        client.request(257, new byte[0]);
        softly.assertThat(sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Override
    boolean isEndpointPart26() {
        return true;
    }

    abstract boolean isEndpointPart27();
}
