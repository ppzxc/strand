package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointCancelTest {

    @Test
    void cancelSendsResetCancelAndReportsCancelledOnce() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.cancel(1);
        client.cancel(1);

        softly.assertThat(Observed.sent(client))
                .isEqualTo("00000014000400000000000000000001" + "0000" + "0000" + "00000004");
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).status()).isEqualTo(1);
        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 0, "")));
        softly.assertThat(Observed.isOpenAndSilent(client)).isTrue();
        softly.assertAll();
    }

    @Test
    void cancelBeforeAnyByteWrittenRemovesTheFrameWithoutReset() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        final long first = client.request(257, new byte[0]);
        client.request(257, new byte[0]);

        client.cancelRequest(first);

        softly.assertThat(ResultEvents.hasSingleResult(client, 1, Status.CANCELLED, Certainty.NOT_PROCESSED))
                .isTrue();
        softly.assertThat(Observed.sent(client)).isEqualTo("0000001001010000000000000000000300000000");
        client.cancelRequest(first);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelByStreamIdBeforeAnyByteWrittenAlsoEndsAsNotProcessed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);

        client.cancel(1);

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(ResultEvents.hasSingleResult(client, 1, Status.CANCELLED, Certainty.NOT_PROCESSED))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void cancelOfAQueuedRequestWithoutNumberEndsItWithoutAStreamId() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.client();
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(client);
        final long ticket = client.request(257, new byte[0]);

        client.cancelRequest(ticket);

        softly.assertThat(ResultEvents.hasSingleResult(client, 0, Status.CANCELLED, Certainty.NOT_PROCESSED))
                .isTrue();
        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelAfterWritingStartedByTicketSendsResetAndReportsUnknown() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        final long ticket = client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.cancelRequest(ticket);

        softly.assertThat(Observed.sent(client)).isEqualTo(HexFrames.RESET_CANCEL_1);
        softly.assertThat(ResultEvents.hasSingleResult(client, 1, Status.CANCELLED, Certainty.UNKNOWN))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void expiringOrCancellingAQueuedRequestLeavesOtherQueuedSendsAlone() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.client();
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(client);
        client.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        final long cancelled = client.request(257, new byte[0]);
        client.request(257, new byte[0], 100);
        final long kept = client.request(257, new byte[0], 10_000);

        client.cancelRequest(cancelled);
        client.cancelRequest(cancelled);
        Drive.advance(client, 101);
        softly.assertThat(Drive.drainEvents(client)).hasSize(2);
        softly.assertThat(client.requestState(kept)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);
        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));

        softly.assertThat(Observed.sent(client))
                .contains(HexFrames.PING_PAYLOAD)
                .contains("0000001001010000000000000000000100000000");
        softly.assertAll();
    }

    @Test
    void cancelAndDeadlineAreIgnoredAfterTheConnectionClosed() {
        final Endpoint client = Handshake.establishedClient();
        final long ticket = client.request(257, new byte[0], 100);
        client.disconnect();
        Drive.drainEvents(client);

        client.cancelRequest(ticket);
        client.cancel(1);
        Drive.advance(client, 1000);

        assertThat(Drive.drainEvents(client)).isEmpty();
    }
}
