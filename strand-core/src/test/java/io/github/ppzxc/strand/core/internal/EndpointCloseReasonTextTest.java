package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointCloseReasonFixture.PREFACE;
import static io.github.ppzxc.strand.core.internal.EndpointCloseReasonFixture.bytes;
import static io.github.ppzxc.strand.core.internal.EndpointCloseReasonFixture.openServer;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointCloseReasonTextTest {

    static StringBuilder newReason() {
        return new StringBuilder();
    }

    @Test
    void applicationCanAttachUtf8ReasonToClose() {
        final Endpoint server = openServer();

        server.close(ErrorCode.NO_ERROR, "hi");

        assertThat(EndpointTest.hex(Drive.drainMessages(server).get(0).bytes()))
                .isEqualTo("0000001e000300000000000000000000000000000000000000000000000000006869");
    }

    @Test
    @SuppressWarnings("NullAway")
    void closeRejectsANullReasonBeforeChangingConnectionState() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();

        softly.assertThatThrownBy(() -> server.close(ErrorCode.NO_ERROR, null))
                .isInstanceOf(NullPointerException.class);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    @SuppressWarnings("NullAway")
    void closeRejectsANullReasonEvenAfterClosingStarted() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        server.close(ErrorCode.NO_ERROR, "first");
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        softly.assertThatThrownBy(() -> server.close(ErrorCode.NO_ERROR, null))
                .isInstanceOf(NullPointerException.class);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void closeReasonIsTruncatedAtTheFrameLimitOnAValidUtf8Boundary() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        final StringBuilder reason = new StringBuilder();
        for (int i = 0; i < 21_836; i++) {
            reason.append('가');
        }

        server.close(ErrorCode.NO_ERROR, reason.toString());

        final byte[] frame = Drive.drainMessages(server).get(0).bytes();
        softly.assertThat(frame).hasSize(65_534);
        softly.assertThat(EndpointTest.hex(Arrays.copyOfRange(frame, frame.length - 3, frame.length)))
                .isEqualTo("eab080");
        softly.assertAll();
    }

    @Test
    void closeReasonPreservesValuesBelowAndExactlyAtTheNegotiatedLimit() {
        for (final int reasonBytes : new int[] {65_503, 65_504}) {
            final Endpoint server = openServer();
            final StringBuilder reason = newReason();
            for (int i = 0; i < reasonBytes; i++) {
                reason.append('a');
            }

            server.close(ErrorCode.NO_ERROR, reason.toString());

            assertThat(Drive.drainMessages(server).get(0).bytes()).hasSize(32 + reasonBytes);
        }
    }

    @Test
    void closeBeforePeerHelloUsesTheSixteenKiBFrameLimit() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Drive.receive(server, bytes(PREFACE));
        Drive.drainMessages(server);
        final StringBuilder reason = new StringBuilder();
        for (int i = 0; i < 20_000; i++) {
            reason.append('x');
        }

        server.close(ErrorCode.NO_ERROR, reason.toString());

        assertThat(Drive.drainMessages(server).get(0).bytes()).hasSize(16_384);
    }
}
