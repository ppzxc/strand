package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class EndpointConfigTest {

    @Test
    void idlePingIsOnByDefaultWithA30SecondInterval() {
        assertThat(EndpointConfig.defaults().idleIntervalMs()).isEqualTo(30_000L);
    }

    @Test
    void anIdleIntervalOfZeroTurnsIdlePingOff() {
        assertThat(EndpointConfig.defaults().idleIntervalMs(0).idleIntervalMs()).isZero();
    }

    @Test
    void validatorsExposeTheRangesTheSettersEnforce() {
        assertThat(EndpointConfig.isValidIdleIntervalMs(0)).isTrue();
        assertThat(EndpointConfig.isValidIdleIntervalMs(-1)).isFalse();
        assertThat(EndpointConfig.isValidIdleIntervalMs(Long.MAX_VALUE / 2 + 1)).isFalse();
        assertThat(EndpointConfig.isPositiveTimeoutMs(0)).isFalse();
        assertThat(EndpointConfig.isPositiveTimeoutMs(1)).isTrue();
        assertThat(EndpointConfig.isPositiveTimeoutMs(Long.MAX_VALUE / 2)).isTrue();
        assertThat(EndpointConfig.isUnsigned32(0)).isTrue();
        assertThat(EndpointConfig.isUnsigned32(0xFFFF_FFFFL)).isTrue();
        assertThat(EndpointConfig.isUnsigned32(0x1_0000_0000L)).isFalse();
        assertThat(EndpointConfig.isUnsigned32(-1)).isFalse();
    }

    @Test
    void maxFrameSizeValidationAcceptsTheCoreBoundsAndRejectsValuesOutsideThem() {
        assertThatCode(() -> EndpointConfig.validateMaxFrameSize(EndpointConfig.MAX_FRAME_SIZE_LOWER_LIMIT))
                .doesNotThrowAnyException();
        assertThatCode(() -> EndpointConfig.validateMaxFrameSize(HelloParams.MAX_FRAME_SIZE_UPPER_LIMIT))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> EndpointConfig.validateMaxFrameSize(EndpointConfig.MAX_FRAME_SIZE_LOWER_LIMIT - 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EndpointConfig.validateMaxFrameSize(HelloParams.MAX_FRAME_SIZE_UPPER_LIMIT + 1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
