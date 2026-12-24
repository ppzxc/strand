package io.github.ppzxc.strand.core.internal;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointDeadlineTest {

    @Test
    void deadlineBeforeAnyByteWrittenDropsTheNumberedFrameWithoutReset() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        final long ticket = client.request(257, new byte[0], 100);
        final long kept = client.request(257, new byte[0]);

        Drive.advance(client, 101);

        softly.assertThat(ResultEvents.hasSingleResult(client, 1, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED))
                .isTrue();
        softly.assertThat(client.requestState(ticket)).isNull();

        softly.assertThat(Observed.sent(client)).isEqualTo("0000001001010000000000000000000300000000");
        softly.assertThat(client.requestState(kept)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        softly.assertAll();
    }

    @Test
    void deadlineOfAQueuedRequestWithoutNumberEndsItWithoutAStreamId() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.client();
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(client);
        final long ticket = client.request(257, new byte[0], 100);
        softly.assertThat(client.requestState(ticket)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);

        Drive.advance(client, 101);

        softly.assertThat(ResultEvents.hasSingleResult(client, 0, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED))
                .isTrue();
        softly.assertThat(client.requestState(ticket)).isNull();
        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void deadlineAfterWritingStartedSendsResetCancelAndReportsUnknown() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0], 100);
        Drive.drainMessages(client);

        Drive.advance(client, 99);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        Drive.advance(client, 2);

        softly.assertThat(Observed.sent(client)).isEqualTo(HexFrames.RESET_CANCEL_1);
        softly.assertThat(ResultEvents.hasSingleResult(client, 1, Status.DEADLINE_EXCEEDED, Certainty.UNKNOWN))
                .isTrue();

        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 0, "")));
        Drive.advance(client, 1000);
        softly.assertThat(Observed.isOpenAndSilent(client)).isTrue();
        softly.assertAll();
    }

    @Test
    void withoutDeadlineOrAfterResponseNothingExpires() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        client.request(257, new byte[0], 100);
        Drive.drainMessages(client);
        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(3, 0, "")));
        Drive.drainEvents(client);

        Drive.advance(client, 1_000_000);

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void deadlineMustBePositive() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();

        softly.assertThat(Observed.throwsIllegalArgumentException(() -> client.request(257, new byte[0], 0)))
                .isTrue();
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }
}
