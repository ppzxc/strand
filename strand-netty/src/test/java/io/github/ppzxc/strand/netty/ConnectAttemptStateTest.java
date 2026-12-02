package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ConnectAttemptStateTest {

    @Test
    void aCancelBeforeConfirmationIsAcceptedRepeatedly() {
        final ConnectAttemptState state = new ConnectAttemptState();

        assertSoftly(softly -> {
            softly.assertThat(state.cancel()).isTrue();
            softly.assertThat(state.cancel()).isTrue();
        });
    }

    @Test
    void aCancelAfterConfirmationIsNotAccepted() {
        final ConnectAttemptState state = new ConnectAttemptState();

        state.confirm();

        assertThat(state.cancel()).isFalse();
    }
}
