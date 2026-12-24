package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

abstract class EndpointPart32 extends EndpointPart31 {

    @Test
    void disconnectFailsPendingRequestsAndClosesOnce() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.disconnect();
        client.disconnect();

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> actual.size() == 2
                        && actual.get(0).kind() == Event.Kind.RESULT
                        && actual.get(0).status() == Status.UNAVAILABLE
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.UNKNOWN::equals)
                                .orElse(false)
                        && actual.get(1).kind() == Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void requestFrameNotYetHandedToTransportEndsAsNotProcessedAndIsNeverSent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);

        client.disconnect();

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> !actual.isEmpty()
                        && actual.get(0).streamId() == 1
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.NOT_PROCESSED::equals)
                                .orElse(false));
        softly.assertAll();
    }

    @Test
    void disconnectAfterClosedEmitsNothing() {
        final Endpoint client = Handshake.establishedClient();
        client.close(1);
        Drive.drainMessages(client);
        Drive.drainEvents(client);

        client.disconnect();

        Observed.assertOpenAndSilent(client);
    }

    @Test
    void closeFrameWithBadLengthIsSilentEvenWhenTheTypeArrivesLater() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes("0000000f"));
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.receive(server, HexFrames.bytes("0003"));

        softly.assertThat(Observed.sent(server)).isEmpty();
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void drainMessagesReturnsEachSentMessageOnceInTheOrderSent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.client();

        final List<OutboundMessage> messages = Drive.drainMessages(client);

        softly.assertThat(messages).hasSize(2);
        softly.assertThat(HexFrames.hex(messages.get(0).bytes())).isEqualTo(HexFrames.PREFACE);
        softly.assertThat(HexFrames.hex(messages.get(1).bytes()))
                .isEqualTo("00000022" + "00010000" + "0000000000000000" + "00000000" + HexFrames.HELLO_DEFAULTS);
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void receivedNoErrorCloseSendsNothing() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));

        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    @Test
    void sentNoErrorCloseSendsOnlyTheCloseFrame() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();

        server.close(ErrorCode.NO_ERROR);

        final List<OutboundMessage> messages = Drive.drainMessages(server);
        softly.assertThat(messages).hasSize(1);
        softly.assertThat(HexFrames.hex(messages.get(0).bytes())).isEqualTo(HexFrames.CLOSE_NO_ERROR);
        softly.assertAll();
    }

    @Test
    void closeSentEndsDeferredRequestsImmediatelyAsNotProcessed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.client();
        Drive.drainMessages(client);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);

        client.close(ErrorCode.NO_ERROR);

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(3);
        for (final Event event : events.subList(0, 2)) {
            softly.assertThat(event.kind()).isEqualTo(Event.Kind.RESULT);
            softly.assertThat(event.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(event.streamId()).isZero();
            softly.assertThat(event.certainty()).contains(Certainty.NOT_PROCESSED);
        }
        softly.assertThat(events.get(2).kind()).isEqualTo(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Override
    boolean isEndpointPart31() {
        return true;
    }

    abstract boolean isEndpointPart32();
}
