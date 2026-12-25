package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointPingRoundTripTest {

    private static final long SECOND = 1_000_000_000L;
    private static final byte[] FIRST_ACK = ack(0);
    private static final byte[] SECOND_ACK = ack(1);

    private static byte[] ack(final int count) {
        return Frames.control(FrameType.PING, Flags.ACK, new byte[] {0, 0, 0, 0, 0, 0, 0, (byte) count});
    }

    private static Endpoint serverWithQueuedIdlePing() {
        final Endpoint server =
                Handshake.establishedWith(EndpointConfig.defaults().idleIntervalMs(1000));
        server.advanceTo(SECOND);
        return server;
    }

    private static void writeAt(final Endpoint endpoint, final long elapsedNanos, final int count) {
        endpoint.observeTime(elapsedNanos);
        endpoint.outputProgress(Drive.nextOutput(endpoint).id(), count);
    }

    private static void receiveAt(final Endpoint endpoint, final long elapsedNanos, final byte[] frame) {
        endpoint.observeTime(elapsedNanos);
        Drive.receive(endpoint, frame);
    }

    @Test
    void theRoundTripCountsFromTheLastByteOfThePingToItsAck() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = serverWithQueuedIdlePing();
        final int length = Drive.nextOutput(server).length();
        writeAt(server, SECOND + 100, 1);
        writeAt(server, SECOND + 200, length - 1);
        softly.assertThat(server.lastPingRoundTripNanos()).isEmpty();

        receiveAt(server, SECOND + 350, FIRST_ACK);

        softly.assertThat(server.lastPingRoundTripNanos()).isEqualTo(OptionalLong.of(150));
        softly.assertAll();
    }

    @Test
    void anAckBeforeThePingIsFullyWrittenIsNotMeasured() {
        final Endpoint server = serverWithQueuedIdlePing();
        writeAt(server, SECOND + 100, 1);

        receiveAt(server, SECOND + 200, FIRST_ACK);

        assertThat(server.lastPingRoundTripNanos()).isEmpty();
    }

    @Test
    void anAckThatMatchesNoPingChangesNothing() {
        final Endpoint server = serverWithQueuedIdlePing();
        writeAt(server, SECOND, Drive.nextOutput(server).length());

        receiveAt(server, SECOND + 200, SECOND_ACK);

        assertThat(server.lastPingRoundTripNanos()).isEmpty();
    }

    @Test
    void theLatestRoundTripReplacesTheEarlierOneAndSurvivesTheEnd() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = serverWithQueuedIdlePing();
        writeAt(server, SECOND, Drive.nextOutput(server).length());
        receiveAt(server, SECOND + 200, FIRST_ACK);

        server.advanceTo(3 * SECOND);
        writeAt(server, 3 * SECOND, Drive.nextOutput(server).length());
        softly.assertThat(server.lastPingRoundTripNanos()).isEqualTo(OptionalLong.of(200));
        receiveAt(server, 3 * SECOND + 70, SECOND_ACK);
        server.disconnect();

        softly.assertThat(server.lastPingRoundTripNanos()).isEqualTo(OptionalLong.of(70));
        softly.assertAll();
    }
}
