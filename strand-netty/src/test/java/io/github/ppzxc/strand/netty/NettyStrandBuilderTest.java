package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import java.time.Duration;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyStrandBuilderTest extends NettyStrandBuilderWork2 {
    @Test
    void aClientWithEveryRequiredSettingBuildsAndWritesTheDocumentedDefaults() {
        final SoftAssertions softly = new SoftAssertions();

        final NettyStrandClient client = complete().build();

        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).limit())
                .isEqualTo(4);
        softly.assertThat(CommonSettings.QUEUE_DEFAULT).isEqualTo(64L * 1024 * 1024);
        softly.assertThat(CommonSettings.FINISH_DEFAULT).isEqualTo(Duration.ofSeconds(5));
        softly.assertAll();
    }

    @Test
    void everyMissingRequiredSettingIsListedTogether() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThatThrownBy(() -> NettyStrandClient.builder().build())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("eventLoopGroup")
                .hasMessageContaining("executor")
                .hasMessageContaining("resourceLimits")
                .hasMessageContaining("preparationDeadline")
                .hasMessageContaining("shutdownGrace")
                .hasMessageContaining("shutdownDeadline")
                .hasMessageContaining("security");
        softly.assertThatThrownBy(() -> NettyStrandServer.builder().build())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("authenticate")
                .hasMessageContaining("handler 또는 handlerFactory");
        softly.assertAll();
    }

    @Test
    void preparationDeadlineMustBePositiveAndFinite() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThatThrownBy(
                        () -> complete().preparationDeadline(Duration.ZERO).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preparationDeadline");
        softly.assertThatThrownBy(() ->
                        complete().preparationDeadline(Duration.ofMillis(-1)).build())
                .isInstanceOf(IllegalArgumentException.class);
        softly.assertThatThrownBy(() -> complete()
                        .preparationDeadline(Duration.ofSeconds(Long.MAX_VALUE / 2))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("너무 크다");
        softly.assertAll();
    }

    @Test
    void shutdownGraceIsNonNegativeAndTheShutdownDeadlineIsPositiveAndLargerThanGrace() {
        final SoftAssertions softly = new SoftAssertions();

        complete().shutdownGrace(Duration.ZERO).build();
        softly.assertThatThrownBy(
                        () -> complete().shutdownGrace(Duration.ofMillis(-1)).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("shutdownGrace");
        softly.assertThatThrownBy(
                        () -> complete().shutdownDeadline(Duration.ZERO).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("shutdownDeadline");
        softly.assertThatThrownBy(() -> complete()
                        .shutdownGrace(Duration.ofSeconds(2))
                        .shutdownDeadline(Duration.ofSeconds(2))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("보다 커야");
        softly.assertAll();
    }

    @Test
    void writeQueueBytesAndCloseFinishDeadlineAreValidated() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThatThrownBy(() -> complete().writeQueueBytes(1).build())
                .isInstanceOf(IllegalArgumentException.class);
        softly.assertThatThrownBy(
                        () -> complete().closeFinishDeadline(Duration.ZERO).build())
                .isInstanceOf(IllegalArgumentException.class);
        complete()
                .writeQueueBytes(EndpointConfig.MIN_FRAME_SIZE)
                .closeFinishDeadline(Duration.ofMillis(1))
                .build();
        softly.assertAll();
    }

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

        softly.assertThatThrownBy(() ->
                        complete().idlePingInterval(Duration.ofNanos(500_000)).build())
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
