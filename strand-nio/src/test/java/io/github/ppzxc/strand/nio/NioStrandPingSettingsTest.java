package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@NullMarked
class NioStrandPingSettingsTest extends NioStrandBuilderFixture {
    private static final String ACK_TIMEOUT_KEY = "ackTimeout";

    @Nested
    class PingSettings {

        @Test
        void idlePingIsOnEvery30SecondsAndAckTimeoutIs5SecondsByDefault() {
            final SoftAssertions softly = new SoftAssertions();
            final CommonSettings.Common common = complete().validate();

            softly.assertThat(common.idleIntervalMs).isEqualTo(30_000L);
            softly.assertThat(common.ackTimeoutMs).isEqualTo(5_000L);
            softly.assertAll();
        }

        @Test
        void subMillisecondDurationsAreRejectedInsteadOfTruncated() {
            final SoftAssertions softly = new SoftAssertions();
            softly.assertThatThrownBy(() -> complete()
                            .idlePingInterval(Duration.ofNanos(500_000))
                            .build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("idlePingInterval");
            softly.assertThatThrownBy(
                            () -> complete().ackTimeout(Duration.ofNanos(1)).build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(ACK_TIMEOUT_KEY);
            softly.assertAll();
        }

        @Test
        void idlePingIntervalAndAckTimeoutAreCarriedToTheCoreConfig() {
            final SoftAssertions softly = new SoftAssertions();
            final CommonSettings.Common common = complete()
                    .idlePingInterval(Duration.ofSeconds(7))
                    .ackTimeout(Duration.ofMillis(1500))
                    .validate();

            softly.assertThat(common.idleIntervalMs).isEqualTo(7_000L);
            softly.assertThat(common.ackTimeoutMs).isEqualTo(1_500L);
            softly.assertAll();
        }

        @Test
        void anIdlePingIntervalOfZeroTurnsIdlePingOff() {
            final CommonSettings.Common common =
                    complete().idlePingInterval(Duration.ZERO).validate();

            assertThat(common.idleIntervalMs).isZero();
        }

        @Test
        void outOfRangeIdlePingIntervalAndAckTimeoutAreRejectedAtBuild() {
            final SoftAssertions softly = new SoftAssertions();
            softly.assertThatThrownBy(() ->
                            complete().idlePingInterval(Duration.ofSeconds(-1)).build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("idlePingInterval");
            softly.assertThatThrownBy(() -> complete()
                            .idlePingInterval(Duration.ofSeconds(Long.MAX_VALUE))
                            .build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("idlePingInterval");
            softly.assertThatThrownBy(() -> complete().ackTimeout(Duration.ZERO).build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(ACK_TIMEOUT_KEY);
            softly.assertThatThrownBy(
                            () -> complete().ackTimeout(Duration.ofSeconds(-1)).build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(ACK_TIMEOUT_KEY);
            softly.assertThatThrownBy(() -> complete()
                            .ackTimeout(Duration.ofSeconds(Long.MAX_VALUE))
                            .build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(ACK_TIMEOUT_KEY);
            softly.assertAll();
        }
    }
}
