package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

abstract class EndpointPart15 extends EndpointPart14 {

    @Test
    void requestStateHasNoStreamNumberBeforeAuth() {
        final Endpoint client = Handshake.clientBeforeAuth();
        final long first = client.request(257, new byte[0]);

        assertThat(client.requestState(first)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);
    }

    @Test
    void authAssignsStreamNumberBeforeTheRequestIsWritten() {
        final Endpoint client = Handshake.clientBeforeAuth();
        final long first = client.request(257, new byte[0]);

        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));

        assertThat(client.requestState(first)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
    }

    @Test
    void outputDrainMarksRequestAsWritingStarted() {
        final Endpoint client = Handshake.clientBeforeAuth();
        final long first = client.request(257, new byte[0]);
        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));
        Drive.drainMessages(client);

        assertThat(client.requestState(first)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);
    }

    @Test
    void cancelRemovesOnlyTheTargetedRequest() {
        final Endpoint client = Handshake.establishedClient();
        final long targeted = client.request(257, new byte[0]);
        Drive.drainMessages(client);
        final long other = client.request(257, new byte[0]);

        client.cancel(1);

        assertThat(Arrays.asList(client.requestState(targeted) == null, client.requestState(other)))
                .containsExactly(true, OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
    }

    @Test
    void requestCutByCloseLastStreamIdLeavesNoRecord() {
        final Endpoint client = Handshake.establishedClient();
        final long kept = client.request(257, new byte[0]);
        final long cut = client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(
                client,
                HexFrames.bytes(HexFrames.CLOSE_NO_ERROR.substring(
                                0, HexFrames.CLOSE_NO_ERROR.length() - HexFrames.NO_STREAM.length())
                        + "0000000000000001"));

        assertThat(Arrays.asList(client.requestState(cut) == null, client.requestState(kept), client.openStreamCount()))
                .containsExactly(true, OwnRequestLedger.RequestState.WRITING_STARTED, 1);
    }

    @Test
    void answeredRequestRecordsDoNotAccumulate() {
        final Endpoint client = Handshake.establishedClient();
        final List<Long> tickets = answerManyRequests(client);

        assertThat(tickets.stream().noneMatch(ticket -> client.requestState(ticket) != null))
                .isTrue();
    }

    @Test
    void answeredRequestsDoNotAccumulateOpenStreams() {
        final Endpoint client = Handshake.establishedClient();
        answerManyRequests(client);

        assertThat(client.openStreamCount()).isZero();
    }

    @Test
    void requestWaitsBeforeTheServerReceivesHello() {
        Observed.assertOpenAndSilent(serverWithDeferredRequest());
    }

    @Override
    boolean isEndpointPart14() {
        return true;
    }

    abstract boolean isEndpointPart15();
}
