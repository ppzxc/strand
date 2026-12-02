package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.List;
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
abstract class EndpointPart28 extends EndpointPart27 {

    @Test
    void oversizeRequestAfterCloseFailsLocallyInsteadOfThrowing() {
        final Endpoint client = establishedClientWithPeerFrameSize(MIN_FRAME_SIZE);
        client.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(client);
        Drive.drainEvents(client);

        client.request(257, new byte[MIN_FRAME_SIZE]);

        assertFailedLocally(client);
    }

    @Test
    void deferredRequestAndPingKeepTheBytesGivenAtCallTime() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);
        final byte[] extensions = bytes("0a0b");
        final byte[] pingPayload = bytes(PING_PAYLOAD);
        client.request(257, extensions);
        client.ping(pingPayload);
        extensions[0] = 0x7f;
        pingPayload[0] = 0x7f;

        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));

        assertThat(sent(client))
                .isEqualTo(HELLO_ACK + AUTH_ANONYMOUS + "0000001800020000000000000000000000000000" + "0102030405060708"
                        + "00000012010100000000000000000001" + "0000" + "0000" + "0a0b");
    }

    @Test
    void deferredPingIsNotARequestForRequestState() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);
        client.ping(bytes(PING_PAYLOAD));

        assertThat(client.requestState(-1)).isNull();
    }

    @Test
    void oversizeRequestDoesNotConsumeATicket() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClientWithPeerFrameSize(MIN_FRAME_SIZE);

        softly.assertThat(throwsIllegalArgumentException(() -> client.request(257, new byte[MIN_FRAME_SIZE])))
                .isTrue();

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(client.request(257, new byte[0])).isZero();
        softly.assertThat(sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Test
    void cancelSendsResetCancelAndReportsCancelledOnce() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.cancel(1);
        client.cancel(1);

        softly.assertThat(sent(client)).isEqualTo("00000014000400000000000000000001" + "0000" + "0000" + "00000004");
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).status()).isEqualTo(1);
        Drive.receive(client, bytes(appFrame(1, 0, "")));
        softly.assertThat(isOpenAndSilent(client)).isTrue();
        softly.assertAll();
    }

    @Test
    void deadlineBeforeAnyByteWrittenDropsTheNumberedFrameWithoutReset() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        final long ticket = client.request(257, new byte[0], 100);
        final long kept = client.request(257, new byte[0]);

        Drive.advance(client, 101);

        softly.assertThat(hasSingleResult(client, 1, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED))
                .isTrue();
        softly.assertThat(client.requestState(ticket)).isNull();

        softly.assertThat(sent(client)).isEqualTo("0000001001010000000000000000000300000000");
        softly.assertThat(client.requestState(kept)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
        softly.assertAll();
    }

    @Test
    void deadlineOfAQueuedRequestWithoutNumberEndsItWithoutAStreamId() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.drainMessages(client);
        final long ticket = client.request(257, new byte[0], 100);
        softly.assertThat(client.requestState(ticket)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);

        Drive.advance(client, 101);

        softly.assertThat(hasSingleResult(client, 0, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED))
                .isTrue();
        softly.assertThat(client.requestState(ticket)).isNull();
        Drive.receive(client, bytes(AUTH_ACK));
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void deadlineAfterWritingStartedSendsResetCancelAndReportsUnknown() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0], 100);
        Drive.drainMessages(client);

        Drive.advance(client, 99);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        Drive.advance(client, 2);

        softly.assertThat(sent(client)).isEqualTo(RESET_CANCEL_1);
        softly.assertThat(hasSingleResult(client, 1, Status.DEADLINE_EXCEEDED, Certainty.UNKNOWN))
                .isTrue();

        Drive.receive(client, bytes(appFrame(1, 0, "")));
        Drive.advance(client, 1000);
        softly.assertThat(isOpenAndSilent(client)).isTrue();
        softly.assertAll();
    }

    @Override
    boolean isEndpointPart27() {
        return true;
    }

    abstract boolean isEndpointPart28();
}
