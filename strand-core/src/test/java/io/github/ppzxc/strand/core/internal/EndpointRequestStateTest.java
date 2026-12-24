package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class EndpointRequestStateTest {

    @Test
    void requestStateHasNoStreamNumberBeforeAuth() {
        final Endpoint client = Handshake.clientBeforeAuth();
        final long first = client.request(257, new byte[0]);

        assertThat(client.requestState(first)).isEqualTo(OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER);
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
    void deferredPingIsNotARequestForRequestState() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);
        client.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));

        assertThat(client.requestState(-1)).isNull();
    }

    private static List<Long> answerManyRequests(final Endpoint client) {
        final List<Long> tickets = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            final long ticket = client.request(257, HexFrames.emptyBody());
            tickets.add(ticket);
            Drive.drainMessages(client);
            Drive.receive(
                    client,
                    HexFrames.bytes("0000001001010000" + String.format(Locale.ROOT, "%016x", 2L * i + 1) + "00000000"));
        }

        return tickets;
    }
}
