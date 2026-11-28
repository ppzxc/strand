package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ConnectAttemptStateTest {

    @Test
    void aCancelBeforeConfirmationIsAcceptedRepeatedly() {
        final ConnectAttemptState state = new ConnectAttemptState();

        assertThat(state.cancel()).isTrue();
        assertThat(state.cancel()).isTrue();
    }

    @Test
    void aCancelAfterConfirmationIsNotAccepted() {
        final ConnectAttemptState state = new ConnectAttemptState();

        state.confirm();

        assertThat(state.cancel()).isFalse();
    }
}
