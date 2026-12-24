package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointLocalCloseTest {

    @Test
    void closeSendsCloseAndClosesWhenNothingIsPending() {
        final Endpoint server = Handshake.serverAfterPreface();

        server.close(ErrorCode.NO_ERROR);

        assertThat(Arrays.asList(Observed.sent(server), Observed.kinds(server)))
                .containsExactly(HexFrames.CLOSE_NO_ERROR, Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void closeDoesNotCloseWhileRequestsArePending() {
        final Endpoint server = Handshake.established();
        server.request(257, new byte[0]);
        Drive.drainMessages(server);

        server.close(ErrorCode.NO_ERROR);

        assertThat(Arrays.asList(Observed.sent(server), Drive.drainEvents(server)))
                .containsExactly(HexFrames.CLOSE_NO_ERROR, Collections.emptyList());
    }

    @Test
    void errorCloseClosesAtOnceAndNoSecondCloseIsSent() {
        final Endpoint server = Handshake.established();

        server.close(ErrorCode.PROTOCOL_ERROR);
        server.close(ErrorCode.NO_ERROR);

        assertThat(Arrays.asList(Observed.sent(server), Observed.kinds(server)))
                .containsExactly(HexFrames.PROTOCOL_CLOSE, Collections.singletonList(Event.Kind.CLOSED));
    }

    @Test
    void closeWithExcessiveUseSendsThatCodeAndClosesTheTransport() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();

        server.close(ErrorCode.EXCESSIVE_USE);

        softly.assertThat(Observed.sent(server))
                .isEqualTo("0000001c00030000000000000000000000000000" + "00000005" + HexFrames.NO_STREAM);
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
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
    void closeLastStreamIdEndsUndrainedRequestsAndTheirFramesAreNeverSent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        client.request(257, new byte[0]);

        Drive.receive(client, HexFrames.bytes(HexFrames.closeNoErrorLast(1)));

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> actual.size() == 1
                        && actual.get(0).streamId() == 3
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.NOT_PROCESSED::equals)
                                .orElse(false));
        softly.assertAll();
    }
}
