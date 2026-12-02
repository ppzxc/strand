package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart29 extends EndpointPart28 {

    @Test
    void withoutDeadlineOrAfterResponseNothingExpires() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        client.request(257, new byte[0], 100);
        Drive.drainMessages(client);
        Drive.receive(client, bytes(appFrame(3, 0, "")));
        Drive.drainEvents(client);

        Drive.advance(client, 1_000_000);

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelBeforeAnyByteWrittenRemovesTheFrameWithoutReset() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        final long first = client.request(257, new byte[0]);
        client.request(257, new byte[0]);

        client.cancelRequest(first);

        softly.assertThat(hasSingleResult(client, 1, Status.CANCELLED, Certainty.NOT_PROCESSED))
                .isTrue();
        softly.assertThat(sent(client)).isEqualTo("0000001001010000000000000000000300000000");
        client.cancelRequest(first);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelByStreamIdBeforeAnyByteWrittenAlsoEndsAsNotProcessed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);

        client.cancel(1);

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(hasSingleResult(client, 1, Status.CANCELLED, Certainty.NOT_PROCESSED))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void cancelOfAQueuedRequestWithoutNumberEndsItWithoutAStreamId() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.drainMessages(client);
        final long ticket = client.request(257, new byte[0]);

        client.cancelRequest(ticket);

        softly.assertThat(hasSingleResult(client, 0, Status.CANCELLED, Certainty.NOT_PROCESSED))
                .isTrue();
        Drive.receive(client, bytes(AUTH_ACK));
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelAfterWritingStartedByTicketSendsResetAndReportsUnknown() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        final long ticket = client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.cancelRequest(ticket);

        softly.assertThat(sent(client)).isEqualTo(RESET_CANCEL_1);
        softly.assertThat(hasSingleResult(client, 1, Status.CANCELLED, Certainty.UNKNOWN))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void deadlineMustBePositive() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();

        softly.assertThat(throwsIllegalArgumentException(() -> client.request(257, new byte[0], 0)))
                .isTrue();
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void expiringOrCancellingAQueuedRequestLeavesOtherQueuedSendsAlone() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.drainMessages(client);
        client.ping(bytes(PING_PAYLOAD));
        final long cancelled = client.request(257, new byte[0]);
        client.request(257, new byte[0], 100);
        final long kept = client.request(257, new byte[0], 10_000);

        client.cancelRequest(cancelled);
        client.cancelRequest(cancelled);
        Drive.advance(client, 101);
        softly.assertThat(Drive.drainEvents(client)).hasSize(2);
        softly.assertThat(client.requestState(kept)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);
        Drive.receive(client, bytes(AUTH_ACK));

        softly.assertThat(sent(client)).contains(PING_PAYLOAD).contains("0000001001010000000000000000000100000000");
        softly.assertAll();
    }

    @Test
    void cancelAndDeadlineAreIgnoredAfterTheConnectionClosed() {
        final Endpoint client = establishedClient();
        final long ticket = client.request(257, new byte[0], 100);
        client.disconnect();
        Drive.drainEvents(client);

        client.cancelRequest(ticket);
        client.cancel(1);
        Drive.advance(client, 1000);

        assertThat(Drive.drainEvents(client)).isEmpty();
    }

    @Override
    boolean isEndpointPart28() {
        return true;
    }

    abstract boolean isEndpointPart29();
}
