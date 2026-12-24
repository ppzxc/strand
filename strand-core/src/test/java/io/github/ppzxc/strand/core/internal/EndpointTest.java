package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointTest extends EndpointPart33 {

    @Override
    boolean isEndpointPart33() {
        return true;
    }

    @Test
    void closeWithLastStreamIdHighBitSetIsMalformedAndClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.closeNoErrorLast(0x8000000000000001L)));

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> actual.size() == 2
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.UNKNOWN::equals)
                                .orElse(false)
                        && actual.get(1).kind() == Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void abandoningTheWaitAfterTheConnectionClosedDoesNothing() {
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));
        Drive.drainEvents(server);

        server.abortClosing();

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void pingWithWrongLengthPayloadIsRejectedLocally() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();

        softly.assertThat(Observed.throwsIllegalArgumentException(() -> client.ping(new byte[3])))
                .isTrue();
        softly.assertThat(Observed.isOpenAndSilent(client)).isTrue();
        softly.assertAll();
    }

    @Test
    void configMaxFrameSizeAcceptsTheLowerBoundAndRejectsBelowIt() {
        final SoftAssertions softly = new SoftAssertions();
        final EndpointConfig defaults = EndpointConfig.defaults();

        softly.assertThat(throwsIllegalArgumentExceptionWithMessage(
                        () -> assertThat(defaults.maxFrameSize(HexFrames.MIN_FRAME_SIZE - 1)
                                        .getMaxFrameSize())
                                .isEqualTo(defaults.getMaxFrameSize()),
                        "16384"))
                .isTrue();
        softly.assertThat(defaults.maxFrameSize(HexFrames.MIN_FRAME_SIZE).getMaxFrameSize())
                .isEqualTo(HexFrames.MIN_FRAME_SIZE);
        softly.assertAll();
    }

    @Test
    void configRejectsOutOfRangeValues() {
        final SoftAssertions softly = new SoftAssertions();
        final EndpointConfig defaults = EndpointConfig.defaults();

        softly.assertThat(Observed.throwsIllegalArgumentException(() ->
                        assertThat(defaults.maxFrameSize(10).getMaxFrameSize()).isEqualTo(defaults.getMaxFrameSize())))
                .isTrue();
        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> assertThat(defaults.maxConcurrentStreams(-1).getMaxConcurrentStreams())
                                .isEqualTo(defaults.getMaxConcurrentStreams())))
                .isTrue();
        softly.assertThat(Observed.throwsIllegalArgumentException(() ->
                        assertThat(defaults.ackTimeoutMs(0).getAckTimeoutMs()).isEqualTo(defaults.getAckTimeoutMs())))
                .isTrue();
        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> assertThat(defaults.authTimeoutMs(0).getAuthTimeoutMs())
                                .isEqualTo(defaults.getAuthTimeoutMs())))
                .isTrue();
        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> assertThat(defaults.idleIntervalMs(-1).getIdleIntervalMs())
                                .isEqualTo(defaults.getIdleIntervalMs())))
                .isTrue();
        softly.assertThat(Observed.throwsIllegalArgumentException(() -> assertThat(defaults.nextStreamId(0)
                                .knownTypes(Collections.emptySet())
                                .getMaxFrameSize())
                        .isEqualTo(defaults.getMaxFrameSize())))
                .isTrue();
        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> assertThat(defaults.maxFrameSize(1_048_577).getMaxFrameSize())
                                .isEqualTo(defaults.getMaxFrameSize())))
                .isTrue();
        softly.assertThat(Observed.throwsIllegalArgumentException(() -> assertThat(
                                defaults.maxConcurrentStreams(0x1_0000_0000L).getMaxConcurrentStreams())
                        .isEqualTo(defaults.getMaxConcurrentStreams())))
                .isTrue();
        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> assertThat(defaults.ackTimeoutMs(Long.MAX_VALUE).getAckTimeoutMs())
                                .isEqualTo(defaults.getAckTimeoutMs())))
                .isTrue();
        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> assertThat(defaults.authTimeoutMs(Long.MAX_VALUE).getAuthTimeoutMs())
                                .isEqualTo(defaults.getAuthTimeoutMs())))
                .isTrue();
        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> assertThat(defaults.idleIntervalMs(Long.MAX_VALUE).getIdleIntervalMs())
                                .isEqualTo(defaults.getIdleIntervalMs())))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void nextStreamIdMustBelongToTheRolesNumberSpace() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> Endpoint.client(EndpointConfig.defaults().nextStreamId(2))))
                .isTrue();
        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> Drive.server(EndpointConfig.defaults().nextStreamId(1))))
                .isTrue();
        softly.assertAll();
    }
}
