package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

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

    private static boolean throwsIllegalArgumentExceptionWithMessage(final Runnable action, final String message) {
        boolean matches = false;
        try {
            action.run();
        } catch (final IllegalArgumentException expected) {
            matches = expected.getMessage() != null && expected.getMessage().contains(message);
        }
        return matches;
    }
}
