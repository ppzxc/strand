package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class AuthenticationResultTest {
    private static final String PEER = "peer";

    @Test
    void acceptedCarriesAnOptionalLifetimeInSeconds() {
        assertSoftly(softly -> {
            softly.assertThat(AuthenticationResult.accepted(PEER).lifetime()).isEmpty();
            softly.assertThat(AuthenticationResult.accepted(PEER, 300).lifetime())
                    .isEqualTo(OptionalLong.of(300));
            softly.assertThat(AuthenticationResult.accepted(PEER, 0xFFFF_FFFFL).lifetime())
                    .isEqualTo(OptionalLong.of(0xFFFF_FFFFL));
        });
    }

    @Test
    void lifetimeOutsideUnsigned32BitRangeIsRejected() {
        assertSoftly(softly -> {
            softly.assertThatThrownBy(() -> AuthenticationResult.accepted(PEER, -1))
                    .isInstanceOf(IllegalArgumentException.class);
            softly.assertThatThrownBy(() -> AuthenticationResult.accepted(PEER, 0x1_0000_0000L))
                    .isInstanceOf(IllegalArgumentException.class);
        });
    }
}
