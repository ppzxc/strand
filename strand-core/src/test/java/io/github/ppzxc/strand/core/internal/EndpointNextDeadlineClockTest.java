package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointNextDeadlineFixture.open;
import static io.github.ppzxc.strand.core.internal.EndpointNextDeadlineFixture.quiet;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointNextDeadlineClockTest {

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

    @Test
    void maximumElapsedNanosDoNotOverflowTheDeadline() {
        final Endpoint server = open(quiet());
        server.advanceTo(Long.MAX_VALUE);
        server.request(257, new byte[0], Long.MAX_VALUE);

        assertThat(server.nextDeadlineNanos()).isEqualTo(OptionalLong.of(Long.MAX_VALUE));
    }

    @Test
    void aFrameReceivedAfterTheObservedInstantRestartsTheIdleIntervalFromThatInstant() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.establishedWith(
                EndpointConfig.defaults().ackTimeoutMs(5000).idleIntervalMs(1000));

        server.observeTime(1_500_000_000L);
        Drive.receive(server, HexFrames.bytes(HexFrames.PING));
        softly.assertThat(Observed.sent(server)).isEqualTo(HexFrames.PING_ACK);
        Drive.advance(server, 2499);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        softly.assertThat(Observed.sent(server)).hasSize(40 + 16);
        softly.assertAll();
    }

    @Test
    void theAuthWaitCountsFromTheObservedInstantOfThePeerHello() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server =
                Handshake.serverAfterPreface(EndpointConfig.defaults().authTimeoutMs(1000));

        server.observeTime(11_000_000_000L);
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);
        Drive.advance(server, 12_000);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        softly.assertThat(Observed.sent(server)).isEqualTo(HexFrames.closeWith(7));
        softly.assertAll();
    }

    @Test
    void observingTheTimeExpiresNothingUntilTheClockAdvancesToTheSameInstant() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = open(quiet());
        server.request(257, new byte[0], 10);

        server.observeTime(20_000_000L);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        server.advanceTo(20_000_000L);

        softly.assertThat(Drive.drainEvents(server)).hasSize(1);
        softly.assertThatIllegalArgumentException().isThrownBy(() -> server.observeTime(19_999_999L));
        softly.assertAll();
    }
}
