package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Resource;
import java.time.Duration;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@NullMarked
class NioStrandClientBuilderTest extends NioStrandBuilderFixture {
    @Nested
    class ClientValidation {

        @Test
        void aClientWithEveryRequiredSettingBuildsAndWritesTheDocumentedDefaults() {
            final SoftAssertions softly = new SoftAssertions();
            final NioStrandClient client = complete().build();

            softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).limit())
                    .isEqualTo(4);
            softly.assertThat(CommonSettings.QUEUE_DEFAULT).isEqualTo(64L * 1024 * 1024);
            softly.assertThat(CommonSettings.FINISH_DEFAULT).isEqualTo(Duration.ofSeconds(5));
            softly.assertAll();
        }

        @Test
        void everyMissingRequiredSettingIsListedTogether() {
            final SoftAssertions softly = new SoftAssertions();
            softly.assertThatThrownBy(() -> NioStrandClient.builder().build())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("executor")
                    .hasMessageContaining("resourceLimits")
                    .hasMessageContaining("preparationDeadline")
                    .hasMessageContaining("shutdownGrace")
                    .hasMessageContaining("shutdownDeadline")
                    .hasMessageContaining("security");
            softly.assertThatThrownBy(() -> NioStrandServer.builder().build())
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
            softly.assertThatThrownBy(() -> complete()
                            .preparationDeadline(Duration.ofMillis(-1))
                            .build())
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
            softly.assertThatThrownBy(() ->
                            complete().shutdownGrace(Duration.ofMillis(-1)).build())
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
    }
}
