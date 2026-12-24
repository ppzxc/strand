package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointRequestSizeTest {

    @Test
    void requestPayloadUpToThePeerMaxFrameSizeIsSent() {
        final Endpoint client = establishedClientWithPeerFrameSize(HexFrames.MIN_FRAME_SIZE);

        client.request(257, new byte[HexFrames.MIN_FRAME_SIZE - HexFrames.EMPTY_FRAME_SIZE]);

        assertThat(Observed.concat(Drive.drainMessages(client))).hasSize(HexFrames.MIN_FRAME_SIZE);
    }

    @Test
    void requestPayloadOverThePeerMaxFrameSizeIsRejectedWithoutSendingOrUsingTheNumber() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClientWithPeerFrameSize(HexFrames.MIN_FRAME_SIZE);

        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> client.request(257, new byte[HexFrames.MIN_FRAME_SIZE - HexFrames.EMPTY_FRAME_SIZE + 1])))
                .isTrue();

        softly.assertThat(Observed.sent(client)).isEmpty();
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        client.request(257, new byte[0]);
        softly.assertThat(Observed.sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Test
    void requestDeferredBeforeTheAuthGateFailsLocallyWhenItsFrameIsOverThePeerMaxFrameSize() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.client();
        Drive.drainMessages(client);
        client.request(257, new byte[HexFrames.MIN_FRAME_SIZE - HexFrames.EMPTY_FRAME_SIZE + 1]);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.receive(
                client,
                HexFrames.bytes(
                        HexFrames.helloWith("0001" + String.format(Locale.ROOT, "%08x", HexFrames.MIN_FRAME_SIZE))));

        softly.assertThat(Observed.sent(client)).isEqualTo(HexFrames.HELLO_ACK + HexFrames.AUTH_ANONYMOUS);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events.get(0).kind()).isEqualTo(Event.Kind.AUTHENTICATED);
        softly.assertThat(ResultEvents.localUnavailableEvents(events.subList(1, events.size())))
                .isTrue();
        client.request(257, new byte[0]);
        softly.assertThat(Observed.sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Test
    void oversizeRequestAfterCloseFailsLocallyInsteadOfThrowing() {
        final Endpoint client = establishedClientWithPeerFrameSize(HexFrames.MIN_FRAME_SIZE);
        client.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(client);
        Drive.drainEvents(client);

        client.request(257, new byte[HexFrames.MIN_FRAME_SIZE]);

        ResultEvents.assertFailedLocally(client);
    }

    @Test
    void oversizeRequestDoesNotConsumeATicket() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClientWithPeerFrameSize(HexFrames.MIN_FRAME_SIZE);

        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> client.request(257, new byte[HexFrames.MIN_FRAME_SIZE])))
                .isTrue();

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(client.request(257, new byte[0])).isZero();
        softly.assertThat(Observed.sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    private static Endpoint establishedClientWithPeerFrameSize(final int maxFrameSize) {
        final Endpoint client = Handshake.client();
        Drive.receive(
                client,
                HexFrames.bytes(HexFrames.helloWith("0001" + String.format(Locale.ROOT, "%08x", maxFrameSize))));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        return client;
    }
}
