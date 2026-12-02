package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointConfigTest {

    @Test
    void idlePingIsOnByDefaultWithA30SecondInterval() {
        assertThat(EndpointConfig.defaults().getIdleIntervalMs()).isEqualTo(30_000L);
    }

    @Test
    void anIdleIntervalOfZeroTurnsIdlePingOff() {
        assertThat(EndpointConfig.defaults().idleIntervalMs(0).getIdleIntervalMs())
                .isZero();
    }

    @Test
    void validatorsExposeTheRangesTheSettersEnforce() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(EndpointConfig.isValidIdleIntervalMs(0)).isTrue();
        softly.assertThat(EndpointConfig.isValidIdleIntervalMs(-1)).isFalse();
        softly.assertThat(EndpointConfig.isValidIdleIntervalMs(Long.MAX_VALUE / 2 + 1))
                .isFalse();
        softly.assertThat(EndpointConfig.isPositiveTimeoutMs(0)).isFalse();
        softly.assertThat(EndpointConfig.isPositiveTimeoutMs(1)).isTrue();
        softly.assertThat(EndpointConfig.isPositiveTimeoutMs(Long.MAX_VALUE / 2))
                .isTrue();
        softly.assertThat(EndpointConfig.isUnsigned32(0)).isTrue();
        softly.assertThat(EndpointConfig.isUnsigned32(0xFFFF_FFFFL)).isTrue();
        softly.assertThat(EndpointConfig.isUnsigned32(0x1_0000_0000L)).isFalse();
        softly.assertThat(EndpointConfig.isUnsigned32(-1)).isFalse();
        softly.assertAll();
    }

    @Test
    void maxFrameSizeValidationAcceptsTheCoreBoundsAndRejectsValuesOutsideThem() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThatCode(() -> EndpointConfig.validateMaxFrameSize(EndpointConfig.MIN_FRAME_SIZE))
                .doesNotThrowAnyException();
        softly.assertThatCode(() -> EndpointConfig.validateMaxFrameSize(HelloParams.MAX_FRAME_SIZE_UPPER_LIMIT))
                .doesNotThrowAnyException();
        softly.assertThatThrownBy(() -> EndpointConfig.validateMaxFrameSize(EndpointConfig.MIN_FRAME_SIZE - 1))
                .isInstanceOf(IllegalArgumentException.class);
        softly.assertThatThrownBy(() -> EndpointConfig.validateMaxFrameSize(HelloParams.MAX_FRAME_SIZE_UPPER_LIMIT + 1))
                .isInstanceOf(IllegalArgumentException.class);
        softly.assertAll();
    }
}
