package io.github.ppzxc.strand.core.internal;

import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointNextDeadlinePart0 {

    static final String PREFACE = "c0de535452300000";
    static final String HELLO = "0000001000010000000000000000000000000000";
    static final String HELLO_ACK = "0000001000010100000000000000000000000000";
    static final String AUTH_ANONYMOUS = "0000001a0005000000000000000000000000000009414e4f4e594d4f5553";
    static final String PING_ACK = "0000001800020100000000000000000000000000" + "0102030405060708";
    static final byte[] PING_PAYLOAD = {1, 2, 3, 4, 5, 6, 7, 8};
    static final long FAR = Long.MAX_VALUE / 4;

    static byte[] bytes(final String hex) {
        return EndpointTest.bytes(hex);
    }

    static EndpointConfig quiet() {
        return EndpointConfig.defaults().idleIntervalMs(0).ackTimeoutMs(FAR).authTimeoutMs(FAR);
    }

    static Endpoint open(final EndpointConfig config) {
        final Endpoint server = Drive.server(config);
        Drive.receive(server, bytes(PREFACE));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    @Test
    void negativeElapsedTimeIsRejectedWithoutChangingTheClock() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = open(quiet());
        Drive.advance(server, 100);
        server.request(257, new byte[0], 500);

        softly.assertThatIllegalArgumentException().isThrownBy(() -> Drive.advance(server, -1));
        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(601));
        softly.assertAll();
    }

    @Test
    void requestDeadlineDoesNotWrapIntoThePast() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = open(quiet());
        Drive.advance(server, 100);
        server.request(257, new byte[0], Long.MAX_VALUE);

        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(Long.MAX_VALUE));
        Drive.advance(server, 1);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void elapsedNanosAdvanceTheClockToAnAbsoluteInstant() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = open(quiet());
        server.advanceTo(100_000_000L);
        server.request(257, new byte[0], 500);
        Drive.drainMessages(server);

        softly.assertThat(server.nextDeadlineNanos()).isEqualTo(OptionalLong.of(601_000_000L));
        server.advanceTo(600_999_999L);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        server.advanceTo(601_000_000L);
        softly.assertThat(Drive.drainEvents(server)).hasSize(1);
        softly.assertThat(server.nextDeadlineNanos()).isEmpty();
        softly.assertAll();
    }

    @Test
    void theSameInstantIsAcceptedAndChangesNothing() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = open(quiet());
        server.advanceTo(5_000_000L);
        server.request(257, new byte[0], 10);

        server.advanceTo(5_000_000L);

        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertThat(server.nextDeadlineNanos()).isEqualTo(OptionalLong.of(16_000_000L));
        softly.assertAll();
    }

    @Test
    void negativeOrRegressingInstantsAreRejectedWithoutChangingState() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = open(quiet());
        server.advanceTo(5_000_000L);
        server.request(257, new byte[0], 10);

        softly.assertThatIllegalArgumentException().isThrownBy(() -> server.advanceTo(-1));
        softly.assertThatIllegalArgumentException().isThrownBy(() -> server.advanceTo(4_999_999L));

        softly.assertThat(server.nextDeadlineNanos()).isEqualTo(OptionalLong.of(16_000_000L));
        server.advanceTo(5_000_000L);
        softly.assertAll();
    }

    abstract boolean isEndpointNextDeadlinePart0();
}
