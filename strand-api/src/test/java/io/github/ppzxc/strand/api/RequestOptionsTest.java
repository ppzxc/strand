package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class RequestOptionsTest {
    @Test
    void distinguishesImmediateDeadlineFromNoDeadlineAndRejectsNegative() {
        assertThat(new Object[] {
                    RequestOptions.noDeadline().deadline().isPresent(),
                    RequestOptions.deadlineAfter(Duration.ZERO).deadline().get(),
                    catchThrowable(() -> RequestOptions.deadlineAfter(Duration.ofNanos(-1)))
                            instanceof IllegalArgumentException
                })
                .containsExactly(false, Duration.ZERO, true);
    }
}
